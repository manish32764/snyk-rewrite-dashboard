package com.snykrewrite.dashboard.advisor.application;

import com.snykrewrite.dashboard.advisor.application.FixPlanReviewPrompt.Scope;
import com.snykrewrite.dashboard.compatibility.workspace.BuildDescriptorReader;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Use case: "let Claude review this repository's fix plan against the real code and make the final call".
 * Reviews run in the background, one at a time (each is a long agent session), and are persisted with the prompt,
 * Claude's report and its per-step decisions.
 */
@Service
public class FixPlanReviewService {

    private static final Logger log = LoggerFactory.getLogger(FixPlanReviewService.class);

    private final CompatibilityEvidence evidence;
    private final CodeAgent agent;
    private final FixPlanReviewPrompt prompts;
    private final FixPlanReviewStore store;
    private final UpgradeGroupService fixPlans;
    private final ProjectService projects;
    private final BuildDescriptorReader buildReader;
    private final JsonMapper json;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "claude-review");
        t.setDaemon(true);
        return t;
    });

    public FixPlanReviewService(CodeAgent agent, FixPlanReviewPrompt prompts, FixPlanReviewStore store,
                                UpgradeGroupService fixPlans, ProjectService projects, BuildDescriptorReader buildReader,
                                JsonMapper json, CompatibilityEvidence evidence) {
        this.evidence = evidence;
        this.agent = agent;
        this.prompts = prompts;
        this.store = store;
        this.fixPlans = fixPlans;
        this.projects = projects;
        this.buildReader = buildReader;
        this.json = json;
    }

    public CodeAgent.Status agentStatus() {
        return agent.status();
    }

    public FixPlanReviewStore.Review request(long projectId, Scope scope) {
        var project = projects.get(projectId);
        Path workspace = projects.locateWorkspace(project).orElseThrow(() -> new DomainRuleViolationException(
                "The repository's source code was not found on disk. Set its local path in the repository's Settings tab."));
        var active = store.active(projectId);
        if (active.isPresent()) {
            return active.get();
        }
        CodeAgent.Status status = agent.status();
        if (!status.ready()) {
            throw new DomainRuleViolationException(status.setupHint());
        }
        var plan = fixPlans.plan(projectId);
        if (plan.solutions().stream().noneMatch(s -> FixPlanReviewPrompt.inScope(s, scope))) {
            throw new DomainRuleViolationException("There are no steps in this scope to review.");
        }
        long id = store.insert(projectId, scope, "(prepared once the compatibility evidence is in)", "[]");
        executor.submit(() -> execute(id, projectId, scope, workspace));
        return store.get(id);
    }

    /** Exactly what Claude would receive for this repository and scope - for transparency, nothing is run. */
    public String previewPrompt(long projectId, Scope scope) {
        var project = projects.get(projectId);
        Path workspace = projects.locateWorkspace(project).orElse(null);
        var plan = fixPlans.plan(projectId);
        if (workspace == null) {
            return prompts.build(plan, scope, null, List.of()).prompt();
        }
        var build = buildReader.read(workspace);
        List<String> buildFiles = build.buildFiles().stream()
                .map(f -> workspace.relativize(f).toString().replace('\\', '/')).sorted().toList();
        return prompts.build(plan, scope, build.buildTool().name(), buildFiles).prompt();
    }

    public FixPlanReviewStore.Review get(long id) {
        return store.get(id);
    }

    public List<FixPlanReviewStore.Review> list(long projectId) {
        projects.get(projectId);
        return store.list(projectId);
    }

    /**
     * 1. binary compatibility evidence for every jar change in scope, 2. the prompt built on the refreshed plan
     * (now carrying those verdicts and findings), 3. Claude's review.
     */
    private void execute(long id, long projectId, Scope scope, Path workspace) {
        store.markRunning(id);
        try {
            var evidence = this.evidence.gather(projectId, fixPlans.plan(projectId), scope, p -> store.progress(id, p));
            store.evidence(id, json.writeValueAsString(evidence));
            var plan = fixPlans.plan(projectId);
            var build = buildReader.read(workspace);
            List<String> buildFiles = build.buildFiles().stream()
                    .map(f -> workspace.relativize(f).toString().replace('\\', '/')).sorted().toList();
            var built = prompts.build(plan, scope, build.buildTool().name(), buildFiles);
            store.prompt(id, built.prompt(), json.writeValueAsString(built.steps()));
            store.progress(id, "Claude is reading the code and the build files");
            String prompt = built.prompt();
            CodeAgent.Run run = agent.run(workspace, prompt);
            if (run.error()) {
                store.fail(id, run.text(), run);
                return;
            }
            ReviewReport report = ReviewReport.parse(run.text(), json);
            store.complete(id, report.markdown(), report.decisions(), run);
        } catch (RuntimeException e) {
            log.warn("Claude review {} failed", id, e);
            store.fail(id, e.getMessage(), null);
        }
    }

    /** Reviews cannot survive a restart: whatever was queued or running is marked failed. */
    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        int n = store.failInterrupted();
        if (n > 0) {
            log.info("Marked {} interrupted Claude review(s) as failed", n);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
