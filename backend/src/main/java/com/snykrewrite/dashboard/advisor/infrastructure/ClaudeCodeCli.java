package com.snykrewrite.dashboard.advisor.infrastructure;

import com.snykrewrite.dashboard.advisor.application.CodeAgent;
import com.snykrewrite.dashboard.config.DashboardProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * {@link CodeAgent} over the local Claude Code CLI in headless mode ({@code claude -p}).
 * <p>
 * Safety: the run is confined to read-only tools (Read, Grep, Glob) - no shell, no edits, no web, no MCP
 * servers - with the repository as working directory, no session persistence, a turn limit and a wall-clock
 * timeout. The prompt goes in over stdin (no command-line length or quoting limits).
 * <p>
 * The executable is the configured one, else {@code claude} on PATH, else {@code ~/.local/bin/claude}, else the
 * newest CLI bundled with the Claude desktop app.
 */
@Component
class ClaudeCodeCli implements CodeAgent {

    private static final Logger log = LoggerFactory.getLogger(ClaudeCodeCli.class);
    private static final List<String> READ_ONLY_TOOLS = List.of("Read", "Grep", "Glob");
    /** Edits stay inside the working directory: the CLI denies writes elsewhere in non-interactive mode. */
    private static final List<String> EDIT_TOOLS = List.of("Read", "Grep", "Glob", "Edit", "Write");
    private static final List<String> DENIED_WHEN_EDITING = List.of("Bash", "NotebookEdit", "WebFetch", "WebSearch", "Task", "Agent");
    private static final List<String> DENIED_TOOLS = List.of("Bash", "Edit", "Write", "NotebookEdit", "WebFetch",
            "WebSearch", "Task", "Agent");
    private static final Duration STATUS_TTL = Duration.ofSeconds(30);

    private final DashboardProperties.Advisor config;
    private final JsonMapper json;
    private final Clock clock;
    private volatile Status cachedStatus;
    private volatile Instant statusAt = Instant.EPOCH;

    ClaudeCodeCli(DashboardProperties properties, JsonMapper json, Clock clock) {
        this.config = properties.advisor();
        this.json = json;
        this.clock = clock;
    }

    @Override
    public Status status() {
        Instant now = clock.instant();
        if (cachedStatus != null && statusAt.plus(STATUS_TTL).isAfter(now)) {
            return cachedStatus;
        }
        Status s = probe();
        cachedStatus = s;
        statusAt = now;
        return s;
    }

    private Status probe() {
        Optional<Path> exe = locate();
        if (exe.isEmpty()) {
            return new Status(false, null, null, false, null,
                    "Claude Code CLI not found. Install it (https://claude.com/claude-code) or set CLAUDE_CLI to its path.");
        }
        String executable = exe.get().toString();
        String version = runQuick(List.of(executable, "--version")).map(String::trim).orElse(null);
        boolean apiKey = System.getenv("ANTHROPIC_API_KEY") != null && !System.getenv("ANTHROPIC_API_KEY").isBlank();
        try {
            JsonNode auth = json.readTree(runQuick(List.of(executable, "auth", "status")).orElse("{}"));
            boolean loggedIn = auth.path("loggedIn").asBoolean(false) || apiKey;
            String method = apiKey ? "api key" : auth.path("authMethod").asString("none");
            return new Status(true, executable, version, loggedIn, method, loggedIn ? null
                    : "Sign the CLI in once, in a terminal: \"" + executable + "\" auth login  (or start the backend with ANTHROPIC_API_KEY set).");
        } catch (RuntimeException e) {
            return new Status(true, executable, version, apiKey, apiKey ? "api key" : "unknown",
                    apiKey ? null : "Could not read the CLI's sign-in state; run \"" + executable + "\" auth status.");
        }
    }

    @Override
    public Run run(Path workspace, String prompt, Options options) {
        Path exe = locate().orElseThrow(() -> new IllegalStateException("Claude Code CLI not found"));
        List<String> cmd = new ArrayList<>(launcher(exe));
        cmd.addAll(List.of("-p", "--output-format", "json",
                "--max-turns", String.valueOf(options.maxTurns() > 0 ? options.maxTurns() : config.maxTurns()),
                "--no-session-persistence", "--strict-mcp-config",
                "--allowedTools", String.join(",", options.allowEdits() ? EDIT_TOOLS : READ_ONLY_TOOLS),
                "--disallowedTools", String.join(",", options.allowEdits() ? DENIED_WHEN_EDITING : DENIED_TOOLS)));
        if (config.model() != null && !config.model().isBlank()) {
            cmd.addAll(List.of("--model", config.model().trim()));
        }
        if (config.maxBudgetUsd() != null) {
            cmd.addAll(List.of("--max-budget-usd", String.valueOf(config.maxBudgetUsd())));
        }
        Path dir = null;
        try {
            dir = Files.createTempDirectory("claude-review-");
            Path in = Files.writeString(dir.resolve("prompt.md"), prompt, StandardCharsets.UTF_8);
            Path out = dir.resolve("out.json");
            Path err = dir.resolve("err.txt");
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(workspace.toFile())
                    .redirectInput(in.toFile()).redirectOutput(out.toFile()).redirectError(err.toFile());
            scrubNestedSessionEnv(pb.environment());
            log.info("Claude review started in {}", workspace);
            Process p = pb.start();
            if (!p.waitFor(config.timeout().toMillis(), TimeUnit.MILLISECONDS)) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                return new Run(true, "Claude did not finish within " + config.timeout().toMinutes() + " minutes.", null, null, null, null);
            }
            String stdout = Files.readString(out, StandardCharsets.UTF_8).trim();
            if (stdout.isEmpty()) {
                return new Run(true, "Claude exited with code " + p.exitValue() + ": "
                        + Files.readString(err, StandardCharsets.UTF_8).trim(), null, null, null, null);
            }
            JsonNode r = json.readTree(stdout);
            List<String> models = new ArrayList<>();
            r.path("modelUsage").propertyNames().forEach(models::add);
            return new Run(r.path("is_error").asBoolean(false), r.path("result").asString(""),
                    r.has("total_cost_usd") ? r.path("total_cost_usd").asDouble() : null,
                    r.has("duration_ms") ? r.path("duration_ms").asLong() : null,
                    r.has("num_turns") ? r.path("num_turns").asInt() : null,
                    models.isEmpty() ? null : String.join(", ", models));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Run(true, "Interrupted", null, null, null, null);
        } catch (IOException | RuntimeException e) {
            return new Run(true, "Could not run Claude: " + e.getMessage(), null, null, null, null);
        } finally {
            deleteQuietly(dir);
        }
    }

    // ------------------------------------------------------------------------------------------------- locating

    Optional<Path> locate() {
        if (config.claudeExecutable() != null && !config.claudeExecutable().isBlank()) {
            Path p = Path.of(config.claudeExecutable().trim());
            return Files.isRegularFile(p) ? Optional.of(p) : Optional.empty();
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        List<String> names = windows ? List.of("claude.exe", "claude.cmd") : List.of("claude");
        for (String dir : System.getenv().getOrDefault("PATH", "").split(java.io.File.pathSeparator)) {
            for (String name : names) {
                Path p = Path.of(dir.isBlank() ? "." : dir).resolve(name);
                if (Files.isRegularFile(p)) {
                    return Optional.of(p);
                }
            }
        }
        Path home = Path.of(System.getProperty("user.home"));
        for (String name : names) {
            Path local = home.resolve(".local").resolve("bin").resolve(name);
            if (Files.isRegularFile(local)) {
                return Optional.of(local);
            }
        }
        // The Claude desktop app ships the CLI under %LOCALAPPDATA%\Claude-Data\<id>\claude-code\<version>\<hash>\claude.exe
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null) {
            Path root = Path.of(localAppData, "Claude-Data");
            if (Files.isDirectory(root)) {
                try (Stream<Path> found = Files.find(root, 5, (p, a) -> a.isRegularFile()
                        && p.getFileName().toString().equalsIgnoreCase("claude.exe")
                        && p.toString().contains("claude-code"))) {
                    return found.max(Comparator.comparing(ClaudeCodeCli::versionKey));
                } catch (IOException e) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** Sort key: the version folder ({@code claude-code/2.1.330/...}) as zero-padded segments. */
    private static String versionKey(Path p) {
        for (Path part : p) {
            String s = part.toString();
            if (s.matches("\\d+(\\.\\d+)+")) {
                StringBuilder key = new StringBuilder();
                for (String seg : s.split("\\.")) {
                    key.append("%08d".formatted(Long.parseLong(seg)));
                }
                return key.toString();
            }
        }
        return "";
    }

    private static List<String> launcher(Path exe) {
        String n = exe.getFileName().toString().toLowerCase();
        return n.endsWith(".cmd") || n.endsWith(".bat") ? List.of("cmd.exe", "/c", exe.toString()) : List.of(exe.toString());
    }

    /** A CLI started from inside another Claude Code session must not think it is nested in it. */
    private static void scrubNestedSessionEnv(Map<String, String> env) {
        env.remove("CLAUDECODE");
        env.remove("CLAUDE_CODE_ENTRYPOINT");
        env.remove("CLAUDE_CODE_SSE_PORT");
    }

    private Optional<String> runQuick(List<String> command) {
        try {
            List<String> cmd = new ArrayList<>(launcher(Path.of(command.getFirst())));
            cmd.addAll(command.subList(1, command.size()));
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true)
                    .redirectInput(ProcessBuilder.Redirect.from(nullDevice()));
            scrubNestedSessionEnv(pb.environment());
            Process p = pb.start();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Optional.empty();
            }
            return Optional.of(new String(out, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static java.io.File nullDevice() {
        return new java.io.File(System.getProperty("os.name", "").toLowerCase().contains("win") ? "NUL" : "/dev/null");
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(f -> {
                try {
                    Files.deleteIfExists(f);
                } catch (IOException ignored) {
                    // temp files are cleaned by the OS eventually
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }
}
