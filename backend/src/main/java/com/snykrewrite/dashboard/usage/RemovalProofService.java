package com.snykrewrite.dashboard.usage;

import com.snykrewrite.dashboard.compatibility.artifact.PomModel;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.verification.application.BuildTools;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * "Try removing it": deletes one declared dependency from its module's pom.xml in a disposable copy, then compiles and
 * runs the tests. Fails to compile = needed by code; tests that pass with it but fail without it = needed at run time;
 * everything builds and the same tests pass = removable (as far as compile and tests can tell).
 */
@Service
public class RemovalProofService {

    private static final Logger log = LoggerFactory.getLogger(RemovalProofService.class);
    private static final Duration TIMEOUT = Duration.ofMinutes(20);
    private static final Pattern DEPENDENCY = Pattern.compile("<dependency>([\\s\\S]*?)</dependency>");

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ProjectService projects;
    private final BuildTools tools;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "removal-proof");
        t.setDaemon(true);
        return t;
    });

    RemovalProofService(JdbcClient jdbc, JsonMapper json, ProjectService projects, BuildTools tools) {
        this.jdbc = jdbc;
        this.json = json;
        this.projects = projects;
        this.tools = tools;
    }

    private record Target(long projectId, String module, String coordinate) {
    }

    public void request(long findingId) {
        Target t = jdbc.sql("SELECT project_id, module, coordinate FROM dependency_finding WHERE id = ? AND finding = 'UNUSED_DECLARED'")
                .param(findingId).query((rs, n) -> new Target(rs.getLong(1), rs.getString(2), rs.getString(3))).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Unused dependency", findingId));
        Path workspace = projects.locateWorkspace(projects.get(t.projectId())).orElseThrow(() -> new DomainRuleViolationException("Sources not found."));
        jdbc.sql("UPDATE dependency_finding SET proof_status = 'QUEUED', proof = NULL WHERE id = ?").param(findingId).update();
        executor.submit(() -> prove(findingId, t, workspace));
    }

    private void prove(long id, Target t, Path workspace) {
        Map<String, Object> result = new LinkedHashMap<>();
        Path dir = null;
        try {
            jdbc.sql("UPDATE dependency_finding SET proof_status = 'RUNNING' WHERE id = ?").param(id).update();
            dir = Files.createDirectories(tools.workDir().resolve("removal-" + id));
            Path copy = dir.resolve("repo");
            tools.copyRepository(workspace, copy);
            List<String> edited = remove(copy, t.module(), t.coordinate());
            result.put("removedFrom", edited);
            if (edited.isEmpty()) {
                done(id, "INCONCLUSIVE", result, "The dependency is not declared in the module's pom.xml directly (it may come from a parent POM or a profile), so it could not be removed automatically.");
                return;
            }
            var project = projects.get(t.projectId());
            int java = project.getJavaRelease() == null ? 17 : Math.max(17, project.getJavaRelease());
            Path jdk = tools.jdkFor(java);
            Path logFile = dir.resolve("without.log");
            var build = tools.run(tools.maven(args()), copy, jdk, logFile, TIMEOUT);
            BuildTools.TestTotals tests = BuildTools.tests(copy);
            Map<String, String> modules = BuildTools.modules(logFile);
            boolean compiled = !modules.isEmpty() && modules.values().stream().allMatch("SUCCESS"::equals) || build.ok();
            result.put("build", Map.of("ok", build.ok(), "seconds", build.seconds(), "errors", BuildTools.errors(logFile, 20)));
            result.put("tests", tests);
            if (build.exitCode() == null) {
                done(id, "INCONCLUSIVE", result, "The build timed out.");
                return;
            }
            if (!compiled) {
                // Was it broken before? Build the unchanged copy to compare.
                Path base = dir.resolve("base");
                tools.copyRepository(workspace, base);
                Path baseLog = dir.resolve("with.log");
                var baseline = tools.run(tools.maven(args()), base, jdk, baseLog, TIMEOUT);
                Map<String, String> baseModules = BuildTools.modules(baseLog);
                List<String> broken = modules.entrySet().stream()
                        .filter(e -> !"SUCCESS".equals(e.getValue()) && "SUCCESS".equals(baseModules.get(e.getKey()))).map(Map.Entry::getKey).toList();
                if (!broken.isEmpty() || baseline.ok()) {
                    done(id, "NEEDED", result, "Needed: without it " + (broken.isEmpty() ? "the build" : "module(s) " + String.join(", ", broken))
                            + " no longer compile(s). " + String.join(" | ", BuildTools.errors(logFile, 2)));
                } else {
                    done(id, "INCONCLUSIVE", result, "The repository does not build even with the dependency, so removing it cannot be judged by its build.");
                }
                return;
            }
            if (!tests.failed().isEmpty()) {
                Path base = dir.resolve("base");
                tools.copyRepository(workspace, base);
                Path baseLog = dir.resolve("with.log");
                tools.run(tools.maven(args()), base, jdk, baseLog, TIMEOUT);
                Set<String> newly = new LinkedHashSet<>(tests.failed());
                newly.removeAll(BuildTools.tests(base).failed());
                result.put("newFailures", newly);
                if (!newly.isEmpty()) {
                    done(id, "NEEDED", result, "Needed at run time: " + newly.size() + " test(s) pass with it and fail without it.");
                    return;
                }
            }
            done(id, "REMOVABLE", result, tests.run() == 0
                    ? "Everything compiles without it. No tests ran, so run-time use is not covered - start the application once before removing it."
                    : "Everything compiles without it and " + (tests.run() - tests.failed().size()) + " of " + tests.run()
                    + " tests pass (the same as with it). Safe to remove as far as the build and tests can tell.");
        } catch (Exception e) {
            log.warn("Removal proof {} failed", id, e);
            done(id, "FAILED", result, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    private static List<String> args() {
        return List.of("-B", "-fae", "test", "-Dmaven.test.failure.ignore=true", "-Denforcer.skip=true", "-Dcheckstyle.skip=true",
                "-Dspotbugs.skip=true", "-Djacoco.skip=true", "-Dmaven.javadoc.skip=true", "-Dgpg.skip=true", "-Ddocker.skip=true",
                "-Djib.skip=true", "-Dfrontend.skip=true", "-Dskip.npm=true", "-Dskip.yarn=true", "-Dlicense.skip=true");
    }

    /** Removes the dependency from the &lt;dependencies&gt; of the module whose artifactId is {@code module} (never from dependencyManagement). */
    static List<String> remove(Path root, String module, String coordinate) throws Exception {
        String group = coordinate.substring(0, coordinate.indexOf(':'));
        String artifact = coordinate.substring(coordinate.indexOf(':') + 1);
        List<String> edited = new ArrayList<>();
        List<Path> poms;
        try (Stream<Path> files = Files.walk(root, 8)) {
            poms = files.filter(p -> p.getFileName().toString().equals("pom.xml")).toList();
        }
        for (Path pom : poms) {
            PomModel model;
            try {
                model = PomModel.read(pom);
            } catch (RuntimeException e) {
                continue;
            }
            if (!module.equals(model.artifactId())) {
                continue;
            }
            String text = Files.readString(pom, StandardCharsets.UTF_8);
            String updated = removeFrom(text, group, artifact);
            if (!updated.equals(text)) {
                Files.writeString(pom, updated, StandardCharsets.UTF_8);
                edited.add(root.relativize(pom).toString().replace('\\', '/'));
            }
        }
        return edited;
    }

    static String removeFrom(String pom, String group, String artifact) {
        int dmStart = pom.indexOf("<dependencyManagement>");
        int dmEnd = pom.indexOf("</dependencyManagement>");
        StringBuilder out = new StringBuilder();
        Matcher m = DEPENDENCY.matcher(pom);
        int last = 0;
        while (m.find()) {
            boolean inManagement = dmStart >= 0 && m.start() > dmStart && m.start() < dmEnd;
            String body = m.group(1);
            boolean match = body.matches("(?s).*<groupId>\\s*" + Pattern.quote(group) + "\\s*</groupId>.*")
                    && body.matches("(?s).*<artifactId>\\s*" + Pattern.quote(artifact) + "\\s*</artifactId>.*");
            if (match && !inManagement) {
                int start = m.start();
                while (start > last && (pom.charAt(start - 1) == ' ' || pom.charAt(start - 1) == '\t')) {
                    start--;
                }
                out.append(pom, last, start);
                int end = m.end();
                if (end < pom.length() && pom.charAt(end) == '\r') {
                    end++;
                }
                if (end < pom.length() && pom.charAt(end) == '\n') {
                    end++;
                }
                last = end;
            }
        }
        out.append(pom.substring(last));
        return out.toString();
    }

    private void done(long id, String status, Map<String, Object> result, String summary) {
        result.put("summary", summary);
        jdbc.sql("UPDATE dependency_finding SET proof_status = ?, proof = ?::jsonb WHERE id = ?")
                .params(status, json.writeValueAsString(result), id).update();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
