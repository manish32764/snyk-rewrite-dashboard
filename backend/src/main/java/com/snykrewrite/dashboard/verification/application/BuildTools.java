package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.config.DashboardProperties;
import org.springframework.stereotype.Component;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The mechanics of proving a step: choosing a JDK, running Maven and Java processes with a timeout and a log file,
 * copying a repository, and reading what a build left behind (errors, Surefire test reports).
 */
@Component
public class BuildTools {

    private static final Set<String> SKIPPED_DIRS = Set.of("target", "build", ".git", ".idea", ".gradle", "node_modules", ".mvn-cache");
    private static final Pattern RELEASE = Pattern.compile("^(?:1\\.)?(\\d+)");

    private final DashboardProperties properties;

    public BuildTools(DashboardProperties properties) {
        this.properties = properties;
    }

    /** Result of one process: exit code (null on timeout), seconds taken, the log file. */
    public record ProcessResult(Integer exitCode, long seconds, Path log) {
        public boolean ok() {
            return exitCode != null && exitCode == 0;
        }
    }

    /** The smallest configured JDK at or above {@code release}, else the newest one, else the dashboard's own. */
    public Path jdkFor(int release) {
        record Jdk(Path home, int version) {
        }
        List<Jdk> jdks = new ArrayList<>();
        for (Path home : properties.verification().jdkHomes() == null ? List.<Path>of() : properties.verification().jdkHomes()) {
            Path java = home.resolve("bin").resolve(windows() ? "java.exe" : "java");
            if (Files.isRegularFile(java)) {
                jdks.add(new Jdk(home, versionOf(home)));
            }
        }
        return jdks.stream().filter(j -> j.version() >= release).min(Comparator.comparingInt(Jdk::version))
                .or(() -> jdks.stream().max(Comparator.comparingInt(Jdk::version)))
                .map(Jdk::home)
                .orElse(Path.of(System.getProperty("java.home")));
    }

    private static int versionOf(Path home) {
        try {
            for (String line : Files.readAllLines(home.resolve("release"))) {
                if (line.startsWith("JAVA_VERSION=")) {
                    Matcher m = RELEASE.matcher(line.substring(13).replace("\"", ""));
                    return m.find() ? Integer.parseInt(m.group(1)) : 0;
                }
            }
        } catch (IOException ignored) {
            // fall through: unknown
        }
        Matcher m = Pattern.compile("jdk-?(\\d+)").matcher(home.toString());
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    public List<String> maven(List<String> args) {
        String mvn = properties.compatibility().mavenExecutable();
        List<String> cmd = new ArrayList<>();
        if (mvn == null || mvn.isBlank()) {
            mvn = windows() ? "mvn.cmd" : "mvn";
        }
        if (windows() && (mvn.endsWith(".cmd") || mvn.endsWith(".bat"))) {
            cmd.addAll(List.of("cmd.exe", "/c", mvn));
        } else {
            cmd.add(mvn);
        }
        cmd.addAll(args);
        return cmd;
    }

    public ProcessResult run(List<String> command, Path dir, Path jdk, Path log, Duration timeout) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
                .redirectInput(ProcessBuilder.Redirect.from(new java.io.File(windows() ? "NUL" : "/dev/null")));
        environment(pb.environment(), jdk);
        long start = System.nanoTime();
        Process p = pb.start();
        boolean done = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (!done) {
            kill(p);
        }
        return new ProcessResult(done ? p.exitValue() : null, (System.nanoTime() - start) / 1_000_000_000L, log);
    }

    /** Starts a long-running process (the twin app) with output to {@code log}. */
    public Process start(List<String> command, Path dir, Path jdk, Path log) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        environment(pb.environment(), jdk);
        return pb.start();
    }

    public static void kill(Process p) {
        p.descendants().forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
    }

    public Path java(Path jdk) {
        return jdk.resolve("bin").resolve(windows() ? "java.exe" : "java");
    }

    private void environment(Map<String, String> env, Path jdk) {
        env.put("JAVA_HOME", jdk.toString());
        String path = env.getOrDefault("Path", env.getOrDefault("PATH", ""));
        String key = env.containsKey("Path") ? "Path" : "PATH";
        env.put(key, jdk.resolve("bin") + java.io.File.pathSeparator + path);
        env.remove("MAVEN_OPTS");
    }

    /** Copies a repository without build output, IDE folders or VCS data. */
    public void copyRepository(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(from) && SKIPPED_DIRS.contains(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile()) {
                    Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    public static void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(f -> {
                try {
                    f.toFile().setWritable(true);
                    Files.deleteIfExists(f);
                } catch (IOException ignored) {
                    // a locked file stays behind; the work dir is temporary
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }

    /** The last {@code lines} lines of a log. */
    public static String tail(Path log, int lines) {
        try {
            List<String> all = Files.readAllLines(log, StandardCharsets.UTF_8);
            return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
        } catch (IOException e) {
            try {
                List<String> all = Files.readAllLines(log, StandardCharsets.ISO_8859_1);
                return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
            } catch (IOException ignored) {
                return "";
            }
        }
    }

    /** The lines that explain a failure: Maven [ERROR]s, exceptions and their causes. */
    public static List<String> errors(Path log, int max) {
        List<String> out = new ArrayList<>();
        try {
            List<String> all = Files.readAllLines(log, StandardCharsets.ISO_8859_1);
            for (int i = 0; i < all.size() && out.size() < max; i++) {
                String l = all.get(i);
                if (l.startsWith("[ERROR]") && !l.contains("To see the full stack trace") && !l.contains("Re-run Maven")
                        && !l.contains("For more information") && !l.contains("[Help 1]") && !l.trim().equals("[ERROR]")
                        || l.contains("APPLICATION FAILED TO START") || l.startsWith("Caused by:")
                        || l.matches("^\\S*(Exception|Error)\\b.*") || l.startsWith("Description:") || l.startsWith("Action:")) {
                    out.add(l.length() > 400 ? l.substring(0, 400) + "…" : l);
                    if (l.startsWith("Description:") || l.startsWith("Action:")) {
                        for (int j = i + 1; j < Math.min(all.size(), i + 4) && out.size() < max; j++) {
                            if (!all.get(j).isBlank()) {
                                out.add("  " + all.get(j).trim());
                            }
                        }
                    }
                }
            }
        } catch (IOException ignored) {
            // no log
        }
        return out;
    }

    private static final Pattern REACTOR_LINE = Pattern.compile("^\\[INFO] (\\S.*?) \\.{2,}\\s*(SUCCESS|FAILURE|SKIPPED)\\b.*");

    /** Per-module outcome from Maven's reactor summary ({@code mall-admin -> SUCCESS}), in build order. */
    public static Map<String, String> modules(Path log) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        try {
            for (String l : Files.readAllLines(log, StandardCharsets.ISO_8859_1)) {
                Matcher m = REACTOR_LINE.matcher(l);
                if (m.matches()) {
                    out.put(m.group(1).trim(), m.group(2));
                }
            }
        } catch (IOException ignored) {
            // no log
        }
        return out;
    }

    /** Totals of every Surefire / Failsafe report under {@code root}, with the names of failed tests. */
    public record TestTotals(int run, int failures, int errors, int skipped, List<String> failed) {
    }

    public static TestTotals tests(Path root) {
        int run = 0, failures = 0, errors = 0, skipped = 0;
        List<String> failed = new ArrayList<>();
        List<Path> reports;
        try (Stream<Path> files = Files.walk(root)) {
            reports = files.filter(p -> p.getFileName().toString().startsWith("TEST-") && p.toString().endsWith(".xml")
                    && (p.toString().contains("surefire-reports") || p.toString().contains("failsafe-reports"))).toList();
        } catch (IOException e) {
            return new TestTotals(0, 0, 0, 0, List.of());
        }
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        try {
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        } catch (Exception ignored) {
            // parser without the feature
        }
        for (Path report : reports) {
            try {
                Element suite = f.newDocumentBuilder().parse(report.toFile()).getDocumentElement();
                run += intAttr(suite, "tests");
                failures += intAttr(suite, "failures");
                errors += intAttr(suite, "errors");
                skipped += intAttr(suite, "skipped");
                NodeList cases = suite.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength() && failed.size() < 25; i++) {
                    Element c = (Element) cases.item(i);
                    if (c.getElementsByTagName("failure").getLength() > 0 || c.getElementsByTagName("error").getLength() > 0) {
                        failed.add(c.getAttribute("classname") + "#" + c.getAttribute("name"));
                    }
                }
            } catch (Exception ignored) {
                // unreadable report
            }
        }
        return new TestTotals(run, failures, errors, skipped, failed);
    }

    private static int intAttr(Element e, String name) {
        try {
            return Integer.parseInt(e.getAttribute(name).trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    public Path workDir() throws IOException {
        return Files.createDirectories(properties.verification().workDir());
    }

    public Duration buildTimeout() {
        return properties.verification().buildTimeout();
    }

    public Duration startupTimeout() {
        return properties.verification().startupTimeout();
    }

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
