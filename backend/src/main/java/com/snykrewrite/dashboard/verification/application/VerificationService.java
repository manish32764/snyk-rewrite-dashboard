package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.advisor.application.CodeAgent;
import com.snykrewrite.dashboard.advisor.application.FixPlanReviewService;
import com.snykrewrite.dashboard.advisor.application.ReviewReport;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Use case: "prove this step". Two levels of proof, each a background run:
 * <ul>
 *   <li><b>Twin app</b> - Claude designs a minimal Spring Boot app with the repository's library combination after the
 *       step; the dashboard generates it from fixed templates, builds it, starts it and probes it with requests.</li>
 *   <li><b>Sandbox build</b> - a disposable copy of the repository; Claude applies the step inside the copy only; the
 *       copy is built with its tests. On failure the unchanged copy is built too, so pre-existing breakage is not
 *       blamed on the step.</li>
 * </ul>
 * Runs are serialised (one at a time) - they are CPU-, disk- and token-heavy.
 */
@Service
public class VerificationService {

    public enum Kind { TWIN_APP, REPO_BUILD }

    private static final Logger log = LoggerFactory.getLogger(VerificationService.class);
    private static final int TWIN_TURNS = 15;
    private static final int SANDBOX_TURNS = 30;

    private final VerificationStore store;
    private final UpgradeGroupService fixPlans;
    private final ProjectService projects;
    private final CodeAgent agent;
    private final FixPlanReviewService reviews;
    private final BuildTools tools;
    private final TwinRunner twins;
    private final JsonMapper json;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "step-verification");
        t.setDaemon(true);
        return t;
    });

    public VerificationService(VerificationStore store, UpgradeGroupService fixPlans, ProjectService projects,
                               CodeAgent agent, FixPlanReviewService reviews, BuildTools tools, JsonMapper json,
                               TwinRunner twins) {
        this.twins = twins;
        this.store = store;
        this.fixPlans = fixPlans;
        this.projects = projects;
        this.agent = agent;
        this.reviews = reviews;
        this.tools = tools;
        this.json = json;
    }

    public VerificationStore.Run request(long projectId, String groupId, Kind kind) {
        return request(projectId, groupId, kind, UpgradeGroupService.Scenario.NONE);
    }

    /** @param scenario the decisions the step was planned under (its plan defines what the step changes) */
    public VerificationStore.Run request(long projectId, String groupId, Kind kind, UpgradeGroupService.Scenario scenario) {
        var project = projects.get(projectId);
        Path workspace = projects.locateWorkspace(project).orElseThrow(() -> new DomainRuleViolationException(
                "The repository's source code was not found on disk. Set its local path in the repository's Settings tab."));
        var existing = store.active(projectId, groupId, kind.name());
        if (existing.isPresent()) {
            return existing.get();
        }
        if (!agent.status().ready()) {
            throw new DomainRuleViolationException(agent.status().setupHint());
        }
        RepoFixPlan plan = fixPlans.plan(projectId, scenario);
        StepState state = StepState.of(plan, groupId);
        long id = store.insert(projectId, groupId, state.step().group().action(), kind.name());
        executor.submit(() -> execute(id, projectId, groupId, kind, workspace, scenario));
        return store.get(id);
    }

    public List<VerificationStore.Run> list(long projectId) {
        projects.get(projectId);
        return store.list(projectId);
    }

    public VerificationStore.Run get(long id) {
        return store.get(id);
    }

    private void execute(long id, long projectId, String groupId, Kind kind, Path workspace, UpgradeGroupService.Scenario scenario) {
        store.running(id);
        Path dir = null;
        try {
            dir = Files.createDirectories(tools.workDir().resolve(kind.name().toLowerCase() + "-" + id));
            RepoFixPlan plan = fixPlans.plan(projectId, scenario);
            StepState state = StepState.of(plan, groupId);
            if (kind == Kind.TWIN_APP) {
                twin(id, plan, state, workspace, dir);
            } else {
                sandbox(id, projectId, plan, state, workspace, dir);
            }
        } catch (Exception e) {
            log.warn("Verification {} failed", id, e);
            store.fail(id, e.getClass().getSimpleName() + ": " + e.getMessage(), null);
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    // --------------------------------------------------------------------------------------------- level 1: twin

    private void twin(long id, RepoFixPlan plan, StepState state, Path workspace, Path dir) throws Exception {
        store.progress(id, "Claude (Sonnet) is reading the repository to design the twin app");
        CodeAgent.Run design = agent.run(workspace, TwinApp.specPrompt(plan.slug(), state, plan.javaRelease()),
                new CodeAgent.Options(false, TWIN_TURNS));
        if (design.error()) {
            store.fail(id, "Claude could not design the twin: " + design.text(), null);
            return;
        }
        String specJson = ReviewReport.parse(design.text(), json).decisions();
        if (specJson == null) {
            store.fail(id, "Claude did not return a twin specification.", design.text());
            return;
        }
        TwinApp.Spec spec = TwinApp.spec(json.readTree(specJson));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changes", state.describe());
        result.put("spec", spec);
        result.put("claude", claude(design));
        String boot = state.bootVersion() != null ? state.bootVersion() : spec.springBootVersion();
        if (boot == null) {
            finish(id, "INCONCLUSIVE", result, "No Spring Boot version found: the twin check needs a Spring Boot repository.", design.costUsd());
            return;
        }
        int javaRelease = Math.max(plan.javaRelease() == null ? 17 : plan.javaRelease(), TwinApp.bootAtLeast3(boot) ? 17 : 8);
        TwinRunner.Outcome outcome = twins.run(dir, boot, javaRelease, state.properties(), state.managed(), spec,
                TwinApp.Options.DEFAULT, "The library combination builds, starts with the repository's settings and serves every probe.",
                p -> store.progress(id, p));
        result.putAll(outcome.result());
        finish(id, outcome.verdict(), result, outcome.summary(), design.costUsd(), outcome.logTail());
    }

    // ---------------------------------------------------------------------------------------- level 2: sandbox

    private void sandbox(long id, long projectId, RepoFixPlan plan, StepState state, Path workspace, Path dir) throws Exception {
        store.progress(id, "Copying the repository to a disposable sandbox");
        Path copy = dir.resolve("repo");
        tools.copyRepository(workspace, copy);
        Map<String, String> before = buildFiles(copy);

        store.progress(id, "Claude (Sonnet) is applying the step inside the sandbox copy");
        CodeAgent.Run edit = agent.run(copy, sandboxPrompt(plan, state, decisionsFor(projectId, state)),
                new CodeAgent.Options(true, SANDBOX_TURNS));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("changes", state.describe());
        result.put("claude", claude(edit));
        if (edit.error()) {
            store.fail(id, "Claude could not apply the step: " + edit.text(), null);
            return;
        }
        String summary = ReviewReport.parse(edit.text(), json).decisions();
        if (summary != null) {
            result.put("edits", json.readTree(summary));
        }
        List<Map<String, Object>> diffs = diff(before, buildFiles(copy), copy);
        result.put("diff", diffs);
        if (diffs.isEmpty()) {
            finish(id, "INCONCLUSIVE", result, "Claude made no change to the build files, so there was nothing to test.", edit.costUsd());
            return;
        }

        int release = plan.javaRelease() == null ? 17 : plan.javaRelease();
        Path jdk = tools.jdkFor(release);
        result.put("jdk", jdk.getFileName().toString());
        store.progress(id, "Building every module with tests enabled (mvn verify)");
        Path logFile = dir.resolve("build.log");
        var build = tools.run(tools.maven(verifyArgs()), copy, jdk, logFile, tools.buildTimeout());
        BuildTools.TestTotals tests = BuildTools.tests(copy);
        Map<String, String> modules = BuildTools.modules(logFile);
        result.put("build", Map.of("ok", build.ok(), "timedOut", build.exitCode() == null, "seconds", build.seconds(),
                "errors", BuildTools.errors(logFile, 30), "modules", modules));
        result.put("tests", tests);
        if (build.ok() && tests.failed().isEmpty()) {
            finish(id, "PASSED", result, tests.run() == 0
                    ? "Every module compiles with the step applied. No tests ran, so behaviour is not covered."
                    : "Every module compiles with the step applied and all " + tests.run() + " tests pass.",
                    edit.costUsd(), BuildTools.tail(logFile, 40));
            return;
        }

        // Something failed: is it the step, or was it failing already?
        store.progress(id, "Something failed - building the unchanged copy to compare");
        Path baselineCopy = dir.resolve("baseline");
        tools.copyRepository(workspace, baselineCopy);
        Path baselineLog = dir.resolve("baseline.log");
        var baseline = tools.run(tools.maven(verifyArgs()), baselineCopy, jdk, baselineLog, tools.buildTimeout());
        BuildTools.TestTotals baseTests = BuildTools.tests(baselineCopy);
        Map<String, String> baseModules = BuildTools.modules(baselineLog);
        result.put("baseline", Map.of("ok", baseline.ok(), "seconds", baseline.seconds(), "tests", baseTests,
                "modules", baseModules, "errors", BuildTools.errors(baselineLog, 15)));

        Set<String> newFailures = new LinkedHashSet<>(tests.failed());
        newFailures.removeAll(baseTests.failed());
        List<String> newlyBroken = modules.entrySet().stream()
                .filter(e -> !"SUCCESS".equals(e.getValue()) && "SUCCESS".equals(baseModules.get(e.getKey())))
                .map(Map.Entry::getKey).toList();
        result.put("newFailures", newFailures);
        result.put("newlyBrokenModules", newlyBroken);
        boolean environment = BuildTools.errors(logFile, 200).stream().anyMatch(l -> l.contains("Connection refused")
                || l.contains("Communications link failure") || l.contains("UnknownHostException") || l.contains("NoNodeAvailable"));
        String preexisting = tests.failed().size() - newFailures.size() > 0
                ? " " + (tests.failed().size() - newFailures.size()) + " test(s) fail without the change too"
                + (environment ? " - they need services the sandbox does not have (database, search, cache...)." : ".")
                : "";
        if (!newFailures.isEmpty() || !newlyBroken.isEmpty()) {
            finish(id, "FAILED", result, "The step breaks something that works today: "
                    + (newlyBroken.isEmpty() ? "" : "module(s) " + String.join(", ", newlyBroken) + " no longer build; ")
                    + (newFailures.isEmpty() ? "" : newFailures.size() + " test(s) newly fail.") + preexisting,
                    edit.costUsd(), BuildTools.tail(logFile, 80));
        } else if (build.ok() || !modules.isEmpty() && modules.values().stream().allMatch("SUCCESS"::equals)) {
            long passed = tests.run() - tests.failed().size();
            finish(id, "PASSED", result, "No new breakage: all " + modules.size() + " modules build with the step applied, and "
                    + passed + " of " + tests.run() + " tests pass." + preexisting, edit.costUsd(), BuildTools.tail(logFile, 40));
        } else {
            finish(id, "INCONCLUSIVE", result, "The build fails with and without the step, so the step cannot be judged by its build."
                    + preexisting, edit.costUsd(), BuildTools.tail(logFile, 80));
        }
    }

    /** Builds every module even when one fails, and runs every test without stopping, so the whole picture is compared. */
    private static List<String> verifyArgs() {
        return List.of("-B", "-fae", "verify", "-DskipTests=false", "-Dmaven.test.skip=false", "-Dmaven.test.failure.ignore=true",
                "-Ddocker.skip=true", "-Ddockerfile.skip=true", "-Djib.skip=true", "-Dmaven.javadoc.skip=true", "-Dgpg.skip=true",
                "-Dcheckstyle.skip=true", "-Dspotbugs.skip=true", "-Djacoco.skip=true");
    }

    private String sandboxPrompt(RepoFixPlan plan, StepState state, List<String> decisions) {
        StringBuilder p = new StringBuilder();
        p.append("# Task: apply one upgrade step to this repository copy\n\n")
                .append("The current directory is a DISPOSABLE COPY of repository `").append(plan.slug()).append("`. ")
                .append("Apply the step below (and the steps it builds on) by editing the build files, exactly as a developer ")
                .append("would in a pull request. The dashboard will then build the copy with its tests.\n\n")
                .append("## Steps to apply, in order\n");
        state.chain().forEach(s -> p.append("- ").append(s.group().action()).append("\n  build change: `")
                .append(s.group().how().replace('\n', ' ')).append("`\n"));
        p.append("\n## Resulting versions\n");
        state.describe().forEach(d -> p.append("- ").append(d).append('\n'));
        if (!decisions.isEmpty()) {
            p.append("\n## Decisions from the earlier code review (follow them)\n");
            decisions.forEach(d -> p.append("- ").append(d).append('\n'));
        }
        p.append("""

                ## Rules
                - Edit only build files (pom.xml / build.gradle) unless a source change is strictly required to compile.
                - Do not disable, delete or change tests. Do not add skip flags.
                - Keep the change minimal: versions, properties, exclusions the step needs - nothing else.
                - Do not run anything.

                ## Answer format
                End with ONE fenced ```json block:
                {"edits": [{"file": string, "change": string}], "notes": string}
                """);
        return p.toString();
    }

    /** The latest Claude review's decisions on the steps in this chain, as one line each. */
    private List<String> decisionsFor(long projectId, StepState state) {
        List<String> out = new ArrayList<>();
        reviews.list(projectId).stream().filter(r -> "COMPLETED".equals(r.status()) && r.decisions() != null).findFirst().ifPresent(r -> {
            Map<Integer, String> groupOfStep = new HashMap<>();
            r.steps().forEach(s -> groupOfStep.put(s.path("step").asInt(), s.path("groupId").asString("")));
            Set<String> chainIds = new LinkedHashSet<>();
            state.chain().forEach(s -> chainIds.add(s.group().id()));
            for (JsonNode d : r.decisions().path("steps")) {
                String groupId = groupOfStep.get(d.path("step").asInt());
                if (groupId != null && chainIds.contains(groupId)) {
                    out.add(d.path("decision").asString("") + (d.path("targetVersion").isMissingNode() || d.path("targetVersion").isNull()
                            ? "" : " -> " + d.path("targetVersion").asString("")) + ": " + d.path("reason").asString(""));
                    d.path("codeChanges").forEach(c -> out.add("  change " + c.path("file").asString("") + ": " + c.path("change").asString("")));
                }
            }
        });
        return out;
    }

    private static Map<String, String> buildFiles(Path root) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.filter(Files::isRegularFile).filter(f -> {
                String n = f.getFileName().toString();
                return n.equals("pom.xml") || n.startsWith("build.gradle") || n.endsWith(".java") && f.toString().contains("src");
            }).toList()) {
                out.put(root.relativize(f).toString().replace('\\', '/'), Files.readString(f, StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    /** Changed files with the lines removed and added (order-preserving set difference - enough to review a version edit). */
    private static List<Map<String, Object>> diff(Map<String, String> before, Map<String, String> after, Path root) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>(before.keySet());
        names.addAll(after.keySet());
        for (String name : names) {
            String a = before.getOrDefault(name, "");
            String b = after.getOrDefault(name, "");
            if (a.equals(b)) {
                continue;
            }
            List<String> oldLines = a.lines().map(String::stripTrailing).toList();
            List<String> newLines = b.lines().map(String::stripTrailing).toList();
            List<String> removed = oldLines.stream().filter(l -> !l.isBlank() && !newLines.contains(l)).limit(40).toList();
            List<String> added = newLines.stream().filter(l -> !l.isBlank() && !oldLines.contains(l)).limit(40).toList();
            out.add(Map.of("file", name, "removed", removed, "added", added));
        }
        return out;
    }

    private static Map<String, Object> claude(CodeAgent.Run run) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", run.model());
        m.put("turns", run.turns());
        m.put("durationMs", run.durationMs());
        m.put("costUsd", run.costUsd());
        return m;
    }

    private void finish(long id, String verdict, Map<String, Object> result, String summary, Double cost) {
        finish(id, verdict, result, summary, cost, null);
    }

    private void finish(long id, String verdict, Map<String, Object> result, String summary, Double cost, String logTail) {
        result.put("summary", summary);
        store.finish(id, verdict, json.writeValueAsString(result), logTail, cost);
    }

    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        int n = store.failInterrupted();
        if (n > 0) {
            log.info("Marked {} interrupted verification run(s) as failed", n);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
