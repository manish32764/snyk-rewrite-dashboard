package com.snykrewrite.dashboard.code;

import com.snykrewrite.dashboard.advisor.application.CodeAgent;
import com.snykrewrite.dashboard.advisor.application.ReviewReport;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import com.snykrewrite.dashboard.verification.application.BuildTools;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Code changes written by Claude instead of OpenRewrite recipes.
 * <p>
 * The repository is copied to a disposable folder and committed to a throw-away git repository; Claude (edit tools
 * confined to that folder, no shell) applies either the upgrade decisions - build files plus every source change the
 * new versions need (javax to jakarta, removed APIs found by the bytecode checks, Spring Boot migration) - or fixes for
 * selected Snyk Code issues. The dashboard then compiles the copy ({@code mvn test-compile}); when it fails, Claude
 * gets the compiler errors for one more round. The result is a {@code git diff} patch the team reviews and applies
 * with {@code git apply}, plus whether it compiles.
 */
@Service
public class ChangeSetService {

    private static final Logger log = LoggerFactory.getLogger(ChangeSetService.class);
    private static final int EDIT_TURNS = 80;
    private static final int REPAIR_TURNS = 40;

    public enum Kind { UPGRADE, CODE_FIX }

    public record ChangeSet(long id, long projectId, String kind, String title, JsonNode request, String status,
                            String verdict, String progress, JsonNode result, String logTail, String error, Double costUsd,
                            Instant requestedAt, Instant startedAt, Instant finishedAt, boolean hasPatch) {
    }

    public record UpgradeRequest(Integer java, String boot, List<String> skip) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ProjectService projects;
    private final UpgradeGroupService plans;
    private final CodeAgent agent;
    private final BuildTools tools;
    private final CodeIssueService codeIssues;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "change-set");
        t.setDaemon(true);
        return t;
    });

    ChangeSetService(JdbcClient jdbc, JsonMapper json, ProjectService projects, UpgradeGroupService plans, CodeAgent agent,
                     BuildTools tools, CodeIssueService codeIssues) {
        this.jdbc = jdbc;
        this.json = json;
        this.projects = projects;
        this.plans = plans;
        this.agent = agent;
        this.tools = tools;
        this.codeIssues = codeIssues;
    }

    // ----------------------------------------------------------------------------------------------- requests

    public ChangeSet upgrade(long projectId, UpgradeRequest req) {
        Path workspace = ready(projectId);
        String title = "Upgrade to Java " + (req.java() == null ? "(today)" : req.java())
                + (req.boot() == null || req.boot().isBlank() ? "" : " + Spring Boot " + req.boot());
        long id = insert(projectId, Kind.UPGRADE, title, json.writeValueAsString(req));
        executor.submit(() -> execute(id, projectId, workspace, Kind.UPGRADE, req, List.of()));
        return get(id);
    }

    public ChangeSet codeFix(long projectId, List<Long> issueIds) {
        if (issueIds == null || issueIds.isEmpty()) {
            throw new DomainRuleViolationException("Select at least one Snyk Code issue to fix.");
        }
        if (issueIds.size() > 60) {
            throw new DomainRuleViolationException("Fix at most 60 issues per change set, so the patch stays reviewable.");
        }
        Path workspace = ready(projectId);
        long id = insert(projectId, Kind.CODE_FIX, "Fix " + issueIds.size() + " Snyk Code issue" + (issueIds.size() == 1 ? "" : "s"),
                json.writeValueAsString(Map.of("issueIds", issueIds)));
        executor.submit(() -> execute(id, projectId, workspace, Kind.CODE_FIX, null, issueIds));
        return get(id);
    }

    private Path ready(long projectId) {
        Path workspace = projects.locateWorkspace(projects.get(projectId)).orElseThrow(() -> new DomainRuleViolationException(
                "The repository's source code was not found on disk. Set its local path in the repository's Settings tab."));
        if (!agent.status().ready()) {
            throw new DomainRuleViolationException(agent.status().setupHint());
        }
        return workspace;
    }

    public List<ChangeSet> list(long projectId) {
        return jdbc.sql("SELECT * FROM change_set WHERE project_id = ? ORDER BY requested_at DESC, id DESC LIMIT 50")
                .param(projectId).query((rs, n) -> map(rs)).list();
    }

    public ChangeSet get(long id) {
        return jdbc.sql("SELECT * FROM change_set WHERE id = ?").param(id).query((rs, n) -> map(rs)).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Change set", id));
    }

    public String patch(long id) {
        return jdbc.sql("SELECT patch FROM change_set WHERE id = ?").param(id).query(String.class).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Change set", id));
    }

    // ---------------------------------------------------------------------------------------------- execution

    private void execute(long id, long projectId, Path workspace, Kind kind, UpgradeRequest req, List<Long> issueIds) {
        jdbc.sql("UPDATE change_set SET status = 'RUNNING', started_at = now() WHERE id = ?").param(id).update();
        Path dir = null;
        double cost = 0;
        try {
            dir = Files.createDirectories(tools.workDir().resolve("changeset-" + id));
            Path copy = dir.resolve("repo");
            progress(id, "Copying the repository to a disposable folder");
            tools.copyRepository(workspace, copy);
            Path gitLog = dir.resolve("git.log");
            git(copy, gitLog, "init", "-q");
            Files.writeString(copy.resolve(".git/info/exclude"), "target/\nbuild/\n.gradle/\n*.class\n");
            git(copy, gitLog, "add", "-A");
            git(copy, gitLog, "-c", "user.email=dashboard@localhost", "-c", "user.name=dashboard", "commit", "-q", "-m", "base", "--no-verify");

            Map<String, Object> result = new LinkedHashMap<>();
            int java;
            String prompt;
            if (kind == Kind.UPGRADE) {
                RepoFixPlan plan = plans.plan(projectId, new UpgradeGroupService.Scenario(req.java(), req.boot()));
                java = req.java() != null ? req.java() : plan.javaRelease() == null ? 17 : plan.javaRelease();
                List<UpgradeGroupService.Solution> steps = plan.solutions().stream()
                        .filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT || req.skip() == null || !req.skip().contains(s.group().id()))
                        .filter(s -> s.requiredJava() == null || s.requiredJava() <= java).toList();
                if (steps.isEmpty()) {
                    finish(id, "NO_CHANGE", result, "These decisions change nothing in this repository.", null, null, 0);
                    return;
                }
                result.put("steps", steps.stream().map(s -> s.group().action()).toList());
                prompt = upgradePrompt(plan, steps, java, sourceFindings(projectId, steps));
            } else {
                Integer release = projects.get(projectId).getJavaRelease();
                java = release == null ? 17 : release;
                List<Map<String, Object>> issues = codeIssues.forFix(projectId, issueIds);
                if (issues.isEmpty()) {
                    finish(id, "NO_CHANGE", result, "The selected issues are no longer open.", null, null, 0);
                    return;
                }
                result.put("issues", issues.size());
                prompt = codeFixPrompt(issues);
            }

            progress(id, "Claude is writing the changes");
            CodeAgent.Run edit = agent.run(copy, prompt, new CodeAgent.Options(true, EDIT_TURNS));
            cost += edit.costUsd() == null ? 0 : edit.costUsd();
            List<Map<String, Object>> rounds = new ArrayList<>();
            rounds.add(round(edit));
            if (edit.error()) {
                fail(id, "Claude could not write the changes: " + edit.text(), cost);
                return;
            }
            putReport(result, edit);

            String patch = diff(copy, gitLog);
            if (patch.isBlank()) {
                result.put("rounds", rounds);
                finish(id, "NO_CHANGE", result, "Claude made no change.", null, null, cost);
                return;
            }
            if (!Files.exists(copy.resolve("pom.xml"))) {
                result.put("rounds", rounds);
                result.put("files", numstat(copy, gitLog));
                finish(id, "NOT_BUILT", result, "Changes written. Not compiled: only Maven builds are compiled by the dashboard.", patch, null, cost);
                return;
            }

            Path jdk = tools.jdkFor(java);
            result.put("jdk", jdk.getFileName().toString());
            Path buildLog = dir.resolve("build-1.log");
            progress(id, "Compiling main and test code with the changes (mvn test-compile, " + jdk.getFileName() + ")");
            BuildTools.ProcessResult build = tools.run(tools.maven(compileArgs()), copy, jdk, buildLog, tools.buildTimeout());
            if (!build.ok() && build.exitCode() != null) {
                List<String> errors = BuildTools.errors(buildLog, 60);
                progress(id, "It does not compile yet - Claude is fixing " + errors.size() + " compiler error line(s)");
                CodeAgent.Run repair = agent.run(copy, repairPrompt(errors, java), new CodeAgent.Options(true, REPAIR_TURNS));
                cost += repair.costUsd() == null ? 0 : repair.costUsd();
                rounds.add(round(repair));
                result.put("firstBuildErrors", errors);
                if (!repair.error()) {
                    buildLog = dir.resolve("build-2.log");
                    progress(id, "Compiling again");
                    build = tools.run(tools.maven(compileArgs()), copy, jdk, buildLog, tools.buildTimeout());
                }
            }
            patch = diff(copy, gitLog);
            result.put("rounds", rounds);
            result.put("files", numstat(copy, gitLog));
            result.put("build", Map.of("ok", build.ok(), "timedOut", build.exitCode() == null, "seconds", build.seconds(),
                    "errors", BuildTools.errors(buildLog, 30), "modules", BuildTools.modules(buildLog)));
            if (build.ok()) {
                finish(id, "COMPILES", result, "The changes compile (main and test code). Run the tests and review the patch before merging.",
                        patch, BuildTools.tail(buildLog, 30), cost);
            } else {
                finish(id, "DOES_NOT_COMPILE", result, build.exitCode() == null ? "The build timed out."
                                : "Still does not compile after one repair round - the remaining errors are listed; the patch is a starting point.",
                        patch, BuildTools.tail(buildLog, 80), cost);
            }
        } catch (Exception e) {
            log.warn("Change set {} failed", id, e);
            fail(id, e.getClass().getSimpleName() + ": " + e.getMessage(), cost);
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    private static List<String> compileArgs() {
        return List.of("-B", "-fae", "test-compile", "-DskipTests", "-Ddocker.skip=true", "-Ddockerfile.skip=true", "-Djib.skip=true",
                "-Dmaven.javadoc.skip=true", "-Dgpg.skip=true", "-Dcheckstyle.skip=true", "-Dspotbugs.skip=true", "-Djacoco.skip=true",
                "-Denforcer.skip=true", "-Dlicense.skip=true", "-Dfrontend.skip=true", "-Dskip.npm=true", "-Dskip.yarn=true");
    }

    private void putReport(Map<String, Object> result, CodeAgent.Run run) {
        String report = ReviewReport.parse(run.text(), json).decisions();
        if (report != null) {
            try {
                result.put("report", json.readTree(report));
            } catch (RuntimeException e) {
                result.put("notes", run.text());
            }
        } else {
            result.put("notes", run.text() == null ? null : run.text().length() > 4000 ? run.text().substring(0, 4000) : run.text());
        }
    }

    private static Map<String, Object> round(CodeAgent.Run run) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", run.model());
        m.put("turns", run.turns());
        m.put("durationMs", run.durationMs());
        m.put("costUsd", run.costUsd());
        m.put("error", run.error());
        return m;
    }

    // ------------------------------------------------------------------------------------------------ prompts

    /** Where the repository's own code uses an API the new versions removed (from the binary checks). */
    private List<String> sourceFindings(long projectId, List<UpgradeGroupService.Solution> steps) {
        Set<String> keys = new LinkedHashSet<>();
        steps.forEach(s -> s.group().members().stream().filter(m -> m.toVersion() != null)
                .forEach(m -> keys.add(m.packageName() + "|" + m.toVersion())));
        if (keys.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT DISTINCT ON (f.symbol, f.location) sp.name, a.to_version, f.symbol, f.detail, f.evidence -> 'usages'
                          FROM compatibility_finding f
                          JOIN compatibility_analysis a ON a.id = f.analysis_id
                          JOIN software_package sp ON sp.id = a.package_id
                         WHERE a.project_id = ? AND a.status = 'COMPLETED'
                           AND f.kind IN ('REMOVED_CLASS_USED_BY_SOURCE', 'REMOVED_MEMBER_USED_BY_SOURCE')
                           AND sp.namespace || ':' || sp.name || '|' || a.to_version = ANY(?)
                         LIMIT 120
                        """)
                .params(projectId, keys.toArray(String[]::new))
                .query((rs, n) -> {
                    StringBuilder b = new StringBuilder().append(rs.getString(1)).append(' ').append(rs.getString(2)).append(": `")
                            .append(rs.getString(3)).append("` - ").append(rs.getString(4));
                    String usages = rs.getString(5);
                    if (usages != null) {
                        JsonNode u = json.readTree(usages);
                        List<String> at = new ArrayList<>();
                        u.forEach(x -> at.add(x.path("file").asString("") + ":" + x.path("line").asInt()));
                        if (!at.isEmpty()) {
                            b.append(" (used at ").append(String.join(", ", at.subList(0, Math.min(8, at.size())))).append(')');
                        }
                    }
                    return b.toString();
                }).list();
    }

    private static String upgradePrompt(RepoFixPlan plan, List<UpgradeGroupService.Solution> steps, int java, List<String> findings) {
        String bootNow = plan.bootVersion();
        String bootTo = steps.stream().filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT)
                .map(s -> s.group().toVersion()).reduce((a, b) -> b).orElse(null);
        boolean jakarta = steps.stream().anyMatch(s -> s.group().jakarta());
        StringBuilder p = new StringBuilder();
        p.append("# Task: apply the team's upgrade decisions to this repository copy\n\n")
                .append("The current directory is a DISPOSABLE COPY of `").append(plan.slug()).append("`. Make every change a developer ")
                .append("would make in the pull request for this upgrade: build files AND Java sources, so the project compiles ")
                .append("(main and test code) with the new versions. The dashboard compiles the copy afterwards.\n\n")
                .append("## Decisions\n- Java ").append(java).append(plan.javaRelease() != null && plan.javaRelease() < java
                        ? " (today " + plan.javaRelease() + "): set the compiler release / java.version to " + java : "").append('\n');
        if (bootTo != null) {
            p.append("- Spring Boot ").append(bootNow).append(" -> ").append(bootTo).append(" in one step\n");
        }
        p.append("\n## Build changes, in order\n");
        steps.forEach(s -> p.append("- ").append(s.group().action()).append("\n  `").append(s.group().how().replace('\n', ' ')).append("`\n"));
        p.append("\n## Resulting library versions\n");
        steps.forEach(s -> s.group().members().stream().filter(m -> m.toVersion() != null && !m.toVersion().equals(m.fromVersion()))
                .limit(25).forEach(m -> p.append("- ").append(m.packageName()).append(' ').append(m.fromVersion()).append(" -> ").append(m.toVersion()).append('\n')));
        if (!findings.isEmpty()) {
            p.append("\n## Your code uses APIs the new versions removed (bytecode analysis) - fix each\n");
            findings.forEach(f -> p.append("- ").append(f).append('\n'));
        }
        p.append("\n## Source migration to do\n");
        if (jakarta) {
            p.append("- Java EE -> Jakarta EE: change imports javax.servlet, javax.persistence, javax.validation, javax.annotation (PostConstruct, PreDestroy, Resource), ")
                    .append("javax.transaction, javax.websocket, javax.ws.rs, javax.mail, javax.inject, javax.xml.bind to jakarta.*. ")
                    .append("Keep JDK packages (javax.sql, javax.crypto, javax.net, javax.naming, javax.management, javax.security.auth, javax.xml.parsers...). ")
                    .append("Replace javax-only libraries with their Jakarta versions (e.g. jakarta.servlet-api, hibernate-validator 8, jjwt 0.11+ with jaxb removed).\n");
        }
        if (bootTo != null && bootNow != null && !bootNow.split("\\.")[0].equals(bootTo.split("\\.")[0])) {
            p.append("- Follow the Spring Boot ").append(bootTo.split("\\.")[0]).append(".x migration guide: WebSecurityConfigurerAdapter -> SecurityFilterChain bean, ")
                    .append("authorizeRequests/antMatchers -> authorizeHttpRequests/requestMatchers, renamed configuration properties (spring.redis -> spring.data.redis, ")
                    .append("server.max-http-header-size -> server.max-http-request-header-size...), removed deprecated APIs, ")
                    .append("spring.factories auto-configuration -> AutoConfiguration.imports, trailing-slash matching off by default, ")
                    .append("Hibernate 6 / Jakarta Persistence changes, springdoc instead of springfox. Spring Boot 4: Jackson 3 (tools.jackson), ")
                    .append("modular starters, removed deprecations of 3.x.\n");
        }
        p.append("- Update plugins whose old versions fail on Java ").append(java).append(" (maven-compiler-plugin 3.11+, lombok 1.18.30+, mapstruct 1.5+, jacoco 0.8.11+).\n");
        p.append("""

                ## Rules
                - Do whatever is needed so `mvn test-compile` succeeds; keep behaviour the same.
                - Do not delete, disable or weaken tests; do not add skip flags; do not remove features.
                - No unrelated refactoring or formatting changes.
                - You cannot run commands; read the code to make sure each change is complete (search for every usage).

                ## Answer format
                End with ONE fenced ```json block:
                {"edits": [{"file": string, "change": string}], "manualFollowUps": [string], "risks": [string]}
                manualFollowUps: what a person must still check (configuration values, behaviour changes, runtime-only issues).
                """);
        return p.toString();
    }

    private String codeFixPrompt(List<Map<String, Object>> issues) {
        StringBuilder p = new StringBuilder();
        p.append("# Task: fix Snyk Code security issues in this repository copy\n\n")
                .append("The current directory is a DISPOSABLE COPY. Fix each issue below where Snyk flagged it, with the smallest ")
                .append("secure change that keeps legitimate behaviour. Snyk's standard fix for the rule is given; adapt it to the code.\n\n")
                .append("## Issues (JSON)\n```json\n").append(json.writeValueAsString(issues)).append("\n```\n");
        p.append("""

                ## Rules
                - Fix the root cause; never suppress, comment out or wrap the finding to silence the scanner.
                - Do not change public APIs or behaviour for valid input. Add a small helper where several places need the same fix.
                - Hard-coded secrets: move them to configuration (application properties with environment placeholders); in tests use obviously fake values.
                - CSRF: do not just re-enable it if the app is a stateless token API - scope the exemption to the stateless paths and say so.
                - When an issue is a false positive or cannot be fixed safely without product decisions, leave the code and explain.
                - Keep the code compiling; you cannot run commands, so check imports and usages.

                ## Answer format
                End with ONE fenced ```json block:
                {"fixes": [{"issueId": number, "fixed": boolean, "file": string, "change": string, "reason": string}], "manualFollowUps": [string]}
                """);
        return p.toString();
    }

    private static String repairPrompt(List<String> errors, int java) {
        return "# Task: make the project compile\n\nThe changes in this directory do not compile yet with Java " + java
                + " (mvn test-compile). Compiler output:\n```\n" + String.join("\n", errors) + "\n```\n"
                + "Fix every error in the sources or build files, keeping the upgrade (do not revert versions) and keeping behaviour. "
                + "Do not delete or disable tests. You cannot run commands.\n\nEnd with ONE fenced ```json block: {\"edits\": [{\"file\": string, \"change\": string}]}";
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private void git(Path dir, Path log, String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "core.autocrlf=false", "-c", "core.safecrlf=false"));
        cmd.addAll(List.of(args));
        BuildTools.ProcessResult r = tools.run(cmd, dir, tools.jdkFor(17), log, Duration.ofMinutes(5));
        if (!r.ok()) {
            throw new IOException("git " + args[0] + " failed: " + BuildTools.tail(log, 10));
        }
    }

    private String diff(Path copy, Path gitLog) throws IOException, InterruptedException {
        git(copy, gitLog, "add", "-A");
        Path out = copy.getParent().resolve("patch.diff");
        Files.deleteIfExists(out);
        List<String> cmd = List.of("git", "-c", "core.autocrlf=false", "diff", "--cached", "--no-color", "--no-ext-diff");
        BuildTools.ProcessResult r = tools.run(cmd, copy, tools.jdkFor(17), out, Duration.ofMinutes(5));
        if (!r.ok()) {
            throw new IOException("git diff failed");
        }
        return Files.readString(out, StandardCharsets.UTF_8);
    }

    private List<Map<String, Object>> numstat(Path copy, Path gitLog) throws IOException, InterruptedException {
        Path out = copy.getParent().resolve("numstat.txt");
        Files.deleteIfExists(out);
        tools.run(List.of("git", "diff", "--cached", "--numstat"), copy, tools.jdkFor(17), out, Duration.ofMinutes(2));
        List<Map<String, Object>> files = new ArrayList<>();
        for (String line : Files.readAllLines(out)) {
            String[] p = line.split("\t");
            if (p.length == 3) {
                files.add(Map.of("file", p[2], "added", p[0].equals("-") ? 0 : Integer.parseInt(p[0]),
                        "removed", p[1].equals("-") ? 0 : Integer.parseInt(p[1])));
            }
        }
        return files;
    }

    private long insert(long projectId, Kind kind, String title, String request) {
        return jdbc.sql("INSERT INTO change_set (project_id, kind, title, request) VALUES (?, ?, ?, ?::jsonb) RETURNING id")
                .params(projectId, kind.name(), title, request).query(Long.class).single();
    }

    private void progress(long id, String text) {
        jdbc.sql("UPDATE change_set SET progress = ? WHERE id = ?").params(text, id).update();
    }

    private void finish(long id, String verdict, Map<String, Object> result, String summary, String patch, String logTail, double cost) {
        result.put("summary", summary);
        jdbc.sql("""
                UPDATE change_set SET status = 'COMPLETED', verdict = ?, result = ?::jsonb, patch = ?, log_tail = ?, cost_usd = ?,
                       progress = NULL, finished_at = now() WHERE id = ?
                """).params(verdict, json.writeValueAsString(result), patch, logTail, cost, id).update();
    }

    private void fail(long id, String error, double cost) {
        jdbc.sql("UPDATE change_set SET status = 'FAILED', error = ?, cost_usd = ?, progress = NULL, finished_at = now() WHERE id = ?")
                .params(error, cost, id).update();
    }

    private ChangeSet map(ResultSet rs) throws SQLException {
        String request = rs.getString("request");
        String result = rs.getString("result");
        java.math.BigDecimal cost = rs.getBigDecimal("cost_usd");
        return new ChangeSet(rs.getLong("id"), rs.getLong("project_id"), rs.getString("kind"), rs.getString("title"),
                request == null ? null : json.readTree(request), rs.getString("status"), rs.getString("verdict"),
                rs.getString("progress"), result == null ? null : json.readTree(result), rs.getString("log_tail"),
                rs.getString("error"), cost == null ? null : cost.doubleValue(), instant(rs.getTimestamp("requested_at")),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")), rs.getString("patch") != null);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        int n = jdbc.sql("UPDATE change_set SET status = 'FAILED', error = 'Interrupted by a restart of the dashboard', finished_at = now() WHERE status IN ('QUEUED', 'RUNNING')")
                .update();
        if (n > 0) {
            log.info("Marked {} interrupted change set(s) as failed", n);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
