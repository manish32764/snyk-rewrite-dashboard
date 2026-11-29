package com.snykrewrite.dashboard.repoimport;

import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.ingestion.application.ReportIngestionService;
import com.snykrewrite.dashboard.inventory.InventoryService;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.project.domain.ProjectSlug;
import com.snykrewrite.dashboard.usage.DependencyAnalysisService;
import com.snykrewrite.dashboard.verification.application.BuildTools;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Adds repositories to the dashboard and analyses them: a local folder of checked-out repositories, a list of Git
 * URLs (optionally with an access token for private repositories) or an Excel / CSV sheet of URLs.
 * <p>
 * Each repository then goes through: clone (Git only) -> register -> Snyk Open Source + Snyk Code scan (when the Snyk
 * CLI is installed and signed in) -> dependency inventory (mvn dependency:tree) -> unused-dependency analysis.
 * <p>
 * Tokens live only in memory for the duration of the clone and are handed to git through environment variables
 * (GIT_CONFIG_*), so they never reach the command line, the repository's .git/config, the database or the logs.
 */
@Service
public class RepoImportService {

    private static final Logger log = LoggerFactory.getLogger(RepoImportService.class);
    private static final Pattern URL = Pattern.compile("(https?://[^\\s,;\"']+|git@[^\\s,;\"']+)");
    private static final Pattern GIT_SSH = Pattern.compile("git@([^:]+):(.+)");

    private final JdbcClient jdbc;
    private final ProjectService projects;
    private final ReportIngestionService ingestion;
    private final InventoryService inventory;
    private final DependencyAnalysisService usage;
    private final BuildTools tools;
    private final DashboardProperties properties;
    private final String snyk;
    private final String git;
    private final Map<Long, String> tokens = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "repo-import");
        t.setDaemon(true);
        return t;
    });

    RepoImportService(JdbcClient jdbc, ProjectService projects, ReportIngestionService ingestion, InventoryService inventory,
                      DependencyAnalysisService usage, BuildTools tools, DashboardProperties properties,
                      @Value("${dashboard.import.snyk-executable:snyk}") String snyk,
                      @Value("${dashboard.import.git-executable:git}") String git) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.ingestion = ingestion;
        this.inventory = inventory;
        this.usage = usage;
        this.tools = tools;
        this.properties = properties;
        this.snyk = snyk;
        this.git = git;
    }

    public record Job(long id, String source, String slug, String sourceUrl, String localPath, String status, String step,
                      String notes, String error, Long projectId, Instant createdAt, Instant finishedAt) {
    }

    public record Tooling(boolean git, boolean snyk, String snykNote, String reposRoot) {
    }

    // ------------------------------------------------------------------------------------------------ requests

    /** Every repository in {@code folder}: the folder itself when it is one, else each sub-folder (and owner/name sub-sub-folder) that is. */
    public List<Job> fromFolder(String folder) {
        if (folder == null || folder.isBlank()) {
            throw new IllegalArgumentException("Enter the folder that holds the checked-out repositories.");
        }
        Path root = Path.of(folder.trim()).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Folder not found on the server: " + root
                    + " (when the app runs in Docker, mount it and use the path inside the container)");
        }
        List<Path> repos = new ArrayList<>();
        if (isRepository(root)) {
            repos.add(root);
        } else {
            for (Path child : children(root)) {
                if (isRepository(child)) {
                    repos.add(child);
                } else {
                    children(child).stream().filter(RepoImportService::isRepository).forEach(repos::add);
                }
            }
        }
        if (repos.isEmpty()) {
            throw new IllegalArgumentException("No repositories found in " + root + " (looked for pom.xml, build.gradle or .git, two levels deep).");
        }
        List<Job> jobs = new ArrayList<>();
        for (Path repo : repos) {
            String slug = slugFor(repo);
            jobs.add(queue("FOLDER", slug, remoteUrl(repo).orElse(null), repo.toString(), null));
        }
        return jobs;
    }

    /** Clones and analyses each URL. {@code token} (optional) is used for the clone only and then forgotten. */
    public List<Job> fromUrls(List<String> urls, String token) {
        Set<String> unique = new LinkedHashSet<>();
        for (String u : urls == null ? List.<String>of() : urls) {
            Matcher m = URL.matcher(u == null ? "" : u.trim());
            while (m.find()) {
                unique.add(m.group(1).replaceAll("[).]+$", ""));
            }
        }
        if (unique.isEmpty()) {
            throw new IllegalArgumentException("No repository URLs found. Use https://github.com/owner/name (one per line).");
        }
        List<Job> jobs = new ArrayList<>();
        for (String url : unique) {
            jobs.add(queue("GIT", slugFromUrl(url), url, null, token == null || token.isBlank() ? null : token.trim()));
        }
        return jobs;
    }

    /** Every URL found in any cell of any sheet (xlsx / xls), or any line of a CSV / text file. */
    public List<Job> fromSheet(String fileName, byte[] content, String token) throws IOException {
        List<String> cells = new ArrayList<>();
        String name = fileName == null ? "" : fileName.toLowerCase();
        if (name.endsWith(".csv") || name.endsWith(".txt")) {
            cells.addAll(List.of(new String(content, StandardCharsets.UTF_8).split("\\R")));
        } else {
            DataFormatter fmt = new DataFormatter();
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                for (Sheet sheet : wb) {
                    for (Row row : sheet) {
                        for (Cell cell : row) {
                            String text = cell.getHyperlink() != null ? cell.getHyperlink().getAddress() : fmt.formatCellValue(cell);
                            if (text != null && !text.isBlank()) {
                                cells.add(text);
                            }
                        }
                    }
                }
            }
        }
        return fromUrls(cells, token);
    }

    public List<Job> list() {
        return jdbc.sql("SELECT * FROM repo_import ORDER BY id DESC LIMIT 300").query((rs, n) -> new Job(rs.getLong("id"),
                rs.getString("source"), rs.getString("slug"), rs.getString("source_url"), rs.getString("local_path"),
                rs.getString("status"), rs.getString("step"), rs.getString("notes"), rs.getString("error"),
                (Long) rs.getObject("project_id"), instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("finished_at")))).list();
    }

    /** Runs a finished or failed import again (public repositories only: the token was not kept). */
    public Job retry(long id) {
        jdbc.sql("UPDATE repo_import SET status = 'QUEUED', step = NULL, error = NULL, notes = NULL, finished_at = NULL WHERE id = ? AND status <> 'RUNNING'")
                .param(id).update();
        executor.submit(() -> run(id));
        return list().stream().filter(j -> j.id() == id).findFirst().orElseThrow();
    }

    public Tooling tooling() {
        boolean hasGit = works(List.of(git, "--version"));
        boolean hasSnyk = works(List.of(snyk, "--version"));
        String note = !hasSnyk ? "Snyk CLI not found: repositories are added and their dependencies resolved, but no Snyk findings are loaded. Install it (npm i -g snyk) and set SNYK_CMD / SNYK_TOKEN."
                : works(List.of(snyk, "whoami", "--experimental")) || System.getenv("SNYK_TOKEN") != null ? null
                : "Snyk CLI found but it may not be signed in: run 'snyk auth' once (or set SNYK_TOKEN).";
        return new Tooling(hasGit, hasSnyk, note, properties.compatibility().reposRoot().toString());
    }

    /** After a restart, imports that were running are run again; queued ones are picked up. */
    @EventListener(ApplicationReadyEvent.class)
    void resume() {
        jdbc.sql("UPDATE repo_import SET status = 'QUEUED' WHERE status = 'RUNNING'").update();
        jdbc.sql("SELECT id FROM repo_import WHERE status = 'QUEUED' ORDER BY id").query(Long.class).list()
                .forEach(id -> executor.submit(() -> run(id)));
    }

    private Job queue(String source, String slug, String url, String localPath, String token) {
        long id = jdbc.sql("INSERT INTO repo_import (source, slug, source_url, local_path) VALUES (?, ?, ?, ?) RETURNING id")
                .params(source, slug, url, localPath).query(Long.class).single();
        if (token != null) {
            tokens.put(id, token);
        }
        executor.submit(() -> run(id));
        return list().stream().filter(j -> j.id() == id).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------------------------------------ the pipeline

    void run(long id) {
        Job job = jdbc.sql("SELECT * FROM repo_import WHERE id = ?").param(id).query((rs, n) -> new Job(rs.getLong("id"),
                rs.getString("source"), rs.getString("slug"), rs.getString("source_url"), rs.getString("local_path"),
                rs.getString("status"), null, null, null, null, null, null)).optional().orElse(null);
        if (job == null || !"QUEUED".equals(job.status())) {
            return;
        }
        jdbc.sql("UPDATE repo_import SET status = 'RUNNING', step = 'starting' WHERE id = ?").param(id).update();
        List<String> notes = new ArrayList<>();
        try {
            ProjectSlug slug = ProjectSlug.of(job.slug());
            Path workspace;
            if ("GIT".equals(job.source())) {
                step(id, "cloning");
                workspace = properties.compatibility().reposRoot().resolve(slug.folderName());
                clone(id, job.sourceUrl(), workspace, notes);
            } else {
                workspace = Path.of(job.localPath());
            }

            step(id, "registering");
            Project project = projects.findOrRegister(slug, buildTool(workspace));
            long projectId = project.getId();
            Path conventional = properties.compatibility().reposRoot().resolve(slug.folderName()).toAbsolutePath().normalize();
            if (!workspace.toAbsolutePath().normalize().equals(conventional)) {
                projects.configure(projectId, workspace.toString(), project.getJavaRelease(), project.getBuildTool());
            }
            jdbc.sql("UPDATE repo_import SET project_id = ? WHERE id = ?").params(projectId, id).update();

            step(id, "Snyk scan");
            scan(id, slug, workspace, project, notes);

            step(id, "resolving dependencies (mvn dependency:tree)");
            inventory.resolveNow(projectId);

            step(id, "queueing unused-dependency analysis");
            if (Files.exists(workspace.resolve("pom.xml"))) {
                usage.request(projectId);
            } else {
                notes.add("Not a Maven build: dependency inventory and unused-dependency analysis skipped.");
            }
            jdbc.sql("UPDATE repo_import SET status = 'DONE', step = NULL, notes = ?, finished_at = now() WHERE id = ?")
                    .params(String.join("\n", notes), id).update();
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Import {} failed", id, e);
            String message = Optional.ofNullable(e.getMessage()).orElse(e.getClass().getSimpleName());
            jdbc.sql("UPDATE repo_import SET status = 'FAILED', error = ?, notes = ?, finished_at = now() WHERE id = ?")
                    .params(redact(message), String.join("\n", notes), id).update();
        } finally {
            tokens.remove(id);
        }
    }

    private void clone(long id, String url, Path target, List<String> notes) throws IOException, InterruptedException {
        String token = tokens.get(id);
        Path logFile = tools.workDir().resolve("import-" + id + "-git.log");
        Files.deleteIfExists(logFile);
        Map<String, String> env = new java.util.HashMap<>();
        env.put("GIT_TERMINAL_PROMPT", "0");
        if (token != null && url.startsWith("https://")) {
            URI uri = URI.create(url);
            env.put("GIT_CONFIG_COUNT", "1");
            env.put("GIT_CONFIG_KEY_0", "http." + uri.getScheme() + "://" + uri.getHost() + "/.extraheader");
            env.put("GIT_CONFIG_VALUE_0", "AUTHORIZATION: basic "
                    + Base64.getEncoder().encodeToString(("x-access-token:" + token).getBytes(StandardCharsets.UTF_8)));
        }
        if (Files.isDirectory(target.resolve(".git"))) {
            notes.add("Already cloned: pulled the latest changes.");
            exec(List.of(git, "-C", target.toString(), "pull", "--ff-only"), target, env, logFile, Duration.ofMinutes(10), "git pull");
        } else {
            if (Files.exists(target) && !isEmpty(target)) {
                throw new IllegalStateException("The folder " + target + " exists and is not a Git checkout; move it away or import it as a folder.");
            }
            Files.createDirectories(target.getParent());
            exec(List.of(git, "-c", "core.longpaths=true", "clone", "--depth", "1", url, target.toString()),
                    target.getParent(), env, logFile, Duration.ofMinutes(20), "git clone");
        }
    }

    private void scan(long id, ProjectSlug slug, Path workspace, Project project, List<String> notes) throws IOException, InterruptedException {
        if (!works(List.of(snyk, "--version"))) {
            notes.add("Snyk CLI not available: no Snyk findings loaded (install it and set SNYK_CMD).");
            return;
        }
        Path dir = Files.createDirectories(tools.workDir().resolve("import-" + id));
        Path deps = dir.resolve(slug.folderName() + "-snyk-dependencies.json");
        Path code = dir.resolve(slug.folderName() + "-snyk-code.json");
        Files.deleteIfExists(deps);
        Files.deleteIfExists(code);
        Map<String, String> env = toolEnv(project);
        Path logFile = dir.resolve("snyk.log");
        Files.deleteIfExists(logFile);
        // Snyk exits 1 when it finds vulnerabilities: the JSON file is what counts.
        exec(List.of(snyk, "test", "--all-projects", "--detection-depth=4", "--maven-skip-wrapper",
                "--exclude=test,tests,example,examples,demo,samples", "--json-file-output=" + deps), workspace, env, logFile, Duration.ofMinutes(25), null);
        if (Files.exists(deps) && Files.size(deps) > 0) {
            ingestion.submit(deps.getFileName().toString(), "application/json", Files.readAllBytes(deps), slug.value());
            notes.add("Snyk Open Source scan loaded.");
        } else {
            notes.add("Snyk Open Source scan produced no report: " + redact(BuildTools.tail(logFile, 3)));
        }
        exec(List.of(snyk, "code", "test", workspace.toString(), "--json-file-output=" + code), workspace, env, logFile, Duration.ofMinutes(20), null);
        if (Files.exists(code) && Files.size(code) > 0) {
            ingestion.submit(code.getFileName().toString(), "application/json", Files.readAllBytes(code), slug.value());
            notes.add("Snyk Code scan loaded.");
        } else {
            notes.add("Snyk Code: no report (no issues, or Snyk Code is not enabled for the organisation).");
        }
    }

    /** Snyk resolves Maven dependencies itself: it needs mvn and a JDK on the PATH. */
    private Map<String, String> toolEnv(Project project) {
        Map<String, String> env = new java.util.HashMap<>();
        int release = project.getJavaRelease() == null ? 17 : Math.max(17, project.getJavaRelease());
        Path jdk = tools.jdkFor(release);
        List<String> mvn = tools.maven(List.of());
        Path mvnBin = Path.of(mvn.getLast()).getParent();
        String path = Optional.ofNullable(System.getenv("PATH")).orElse(System.getenv("Path"));
        env.put("JAVA_HOME", jdk.toString());
        env.put(System.getenv("Path") != null ? "Path" : "PATH",
                jdk.resolve("bin") + File.pathSeparator + (mvnBin == null ? "" : mvnBin + File.pathSeparator) + path);
        return env;
    }

    private void exec(List<String> command, Path dir, Map<String, String> env, Path logFile, Duration timeout, String failIfNonZero)
            throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(command);
        if (windows() && !cmd.getFirst().toLowerCase().endsWith(".exe")) {
            cmd.addAll(0, List.of("cmd.exe", "/c"));
        }
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()))
                .redirectInput(ProcessBuilder.Redirect.from(new File(windows() ? "NUL" : "/dev/null")));
        pb.environment().putAll(env);
        Process p = pb.start();
        if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            BuildTools.kill(p);
            throw new IllegalStateException((failIfNonZero == null ? cmd.get(windows() ? 2 : 0) : failIfNonZero) + " timed out after " + timeout.toMinutes() + " min");
        }
        if (failIfNonZero != null && p.exitValue() != 0) {
            throw new IllegalStateException(failIfNonZero + " failed: " + redact(BuildTools.tail(logFile, 6)));
        }
    }

    private boolean works(List<String> command) {
        try {
            List<String> cmd = new ArrayList<>(command);
            if (windows() && !cmd.getFirst().toLowerCase().endsWith(".exe")) {
                cmd.addAll(0, List.of("cmd.exe", "/c"));
            }
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectInput(ProcessBuilder.Redirect.from(new File(windows() ? "NUL" : "/dev/null"))).start();
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                BuildTools.kill(p);
                return false;
            }
            return p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void step(long id, String step) {
        jdbc.sql("UPDATE repo_import SET step = ? WHERE id = ?").params(step, id).update();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    static boolean isRepository(Path dir) {
        return Files.isDirectory(dir) && (Files.exists(dir.resolve("pom.xml")) || Files.exists(dir.resolve("build.gradle"))
                || Files.exists(dir.resolve("build.gradle.kts")) || Files.isDirectory(dir.resolve(".git")));
    }

    private static List<Path> children(Path dir) {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().startsWith(".")).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static boolean isEmpty(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.findAny().isEmpty();
        }
    }

    /** owner/name from the checkout's origin remote, else from an {@code owner__name} folder, else {@code local/<folder>}. */
    static String slugFor(Path repo) {
        Optional<String> remote = remoteUrl(repo);
        if (remote.isPresent()) {
            return slugFromUrl(remote.get());
        }
        String name = repo.getFileName().toString();
        return name.contains("__") ? ProjectSlug.of(name).value() : "local/" + name;
    }

    /** Reads {@code [remote "origin"] url} from .git/config without running git. */
    static Optional<String> remoteUrl(Path repo) {
        Path config = repo.resolve(".git").resolve("config");
        if (!Files.isRegularFile(config)) {
            return Optional.empty();
        }
        try {
            boolean origin = false;
            for (String line : Files.readAllLines(config)) {
                String t = line.trim();
                if (t.startsWith("[")) {
                    origin = t.equals("[remote \"origin\"]");
                } else if (origin && t.startsWith("url")) {
                    String url = t.substring(t.indexOf('=') + 1).trim().replaceAll("://[^/@]+@", "://");
                    return Optional.of(url);
                }
            }
        } catch (IOException ignored) {
            // no remote
        }
        return Optional.empty();
    }

    /** {@code https://github.com/owner/name(.git)}, {@code git@host:owner/name.git} or any host: the last two path segments. */
    static String slugFromUrl(String url) {
        String u = url.trim();
        Matcher ssh = GIT_SSH.matcher(u);
        String path = ssh.matches() ? ssh.group(2) : u.replaceFirst("^[a-z]+://[^/]+/", "");
        path = path.replaceAll("\\.git$", "").replaceAll("/+$", "");
        String[] parts = path.split("/");
        if (parts.length >= 2) {
            return parts[0] + "/" + parts[1];
        }
        return "local/" + parts[parts.length - 1];
    }

    private BuildTool buildTool(Path workspace) {
        if (Files.exists(workspace.resolve("pom.xml"))) {
            return BuildTool.MAVEN;
        }
        if (Files.exists(workspace.resolve("build.gradle")) || Files.exists(workspace.resolve("build.gradle.kts"))) {
            return BuildTool.GRADLE;
        }
        return BuildTool.UNKNOWN;
    }

    /** Removes anything that looks like a credential from text shown to users. */
    static String redact(String text) {
        if (text == null) {
            return null;
        }
        return text.replaceAll("(gh[pousr]_|github_pat_)[A-Za-z0-9_]+", "***")
                .replaceAll("(?i)(authorization:\\s*\\w+\\s+)\\S+", "$1***")
                .replaceAll("://[^/@\\s]+@", "://***@");
    }

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
