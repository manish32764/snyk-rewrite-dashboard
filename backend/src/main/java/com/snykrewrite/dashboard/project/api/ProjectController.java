package com.snykrewrite.dashboard.project.api;

import com.snykrewrite.dashboard.findings.application.IssueQueryService;
import com.snykrewrite.dashboard.findings.application.IssueQueryService.IssueCriteria;
import com.snykrewrite.dashboard.findings.application.IssueQueryService.IssueView;
import com.snykrewrite.dashboard.findings.application.IssueQueryService.SnapshotView;
import com.snykrewrite.dashboard.findings.application.IssueTriageService;
import com.snykrewrite.dashboard.findings.domain.IssueStatus;
import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.portfolio.PortfolioFilter;
import com.snykrewrite.dashboard.portfolio.PortfolioQueryService;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.ProjectRow;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.shared.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Validated
@RestController
@RequestMapping("/api")
class ProjectController {

    private final ProjectService projects;
    private final PortfolioQueryService portfolio;
    private final IssueQueryService issues;
    private final IssueTriageService triage;

    ProjectController(ProjectService projects, PortfolioQueryService portfolio, IssueQueryService issues,
                      IssueTriageService triage) {
        this.projects = projects;
        this.portfolio = portfolio;
        this.issues = issues;
        this.triage = triage;
    }

    record ProjectDetail(ProjectRow summary, String sourceUrl, String localPath, String resolvedWorkspace,
                         Integer targetJavaRelease) {
    }

    record PlanJava(@Min(1) @Max(99) Integer release) {
    }

    /** The Java release the team decided to move to (Upgrade planner step 1); null clears it. */
    @org.springframework.web.bind.annotation.PutMapping("/projects/{id}/target-java")
    ProjectDetail planJava(@PathVariable long id, @RequestBody @Validated PlanJava body) {
        projects.planJava(id, body.release());
        return get(id);
    }

    record ConfigureProject(String localPath, @Min(1) @Max(99) Integer javaRelease, BuildTool buildTool) {
    }

    @GetMapping("/projects/{id}")
    ProjectDetail get(@PathVariable long id) {
        Project project = projects.get(id);
        ProjectRow row = portfolio.projects(new PortfolioFilter(null, List.of(id), null, null), "risk", 0, 1)
                .items().stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Project", id));
        return new ProjectDetail(row, project.getSourceUrl(), project.getLocalPath(),
                projects.locateWorkspace(project).map(Object::toString).orElse(null), project.getTargetJavaRelease());
    }

    @PatchMapping("/projects/{id}")
    ProjectDetail configure(@PathVariable long id, @RequestBody @Validated ConfigureProject body) {
        projects.configure(id, body.localPath(), body.javaRelease(), body.buildTool());
        return get(id);
    }

    @GetMapping("/projects/{id}/issues")
    PageResponse<IssueView> issues(@PathVariable long id,
                                   @RequestParam(required = false) IssueStatus status,
                                   @RequestParam(required = false) IssueType type,
                                   @RequestParam(required = false) Severity severity,
                                   @RequestParam(required = false) String search,
                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                   @RequestParam(defaultValue = "50") @Min(1) @Max(500) int size) {
        projects.get(id);
        return issues.issues(id, new IssueCriteria(status, type, severity, search), page, size);
    }

    @GetMapping("/projects/{id}/snapshots")
    List<SnapshotView> snapshots(@PathVariable long id) {
        projects.get(id);
        return issues.snapshots(id);
    }

    @PostMapping("/issues/{issueId}/ignore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ignore(@PathVariable long issueId) {
        triage.ignore(issueId);
    }

    @PostMapping("/issues/{issueId}/unignore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unignore(@PathVariable long issueId) {
        triage.unignore(issueId);
    }
}
