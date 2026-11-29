package com.snykrewrite.dashboard.compatibility.application;

import com.snykrewrite.dashboard.catalog.PackageCatalog;
import com.snykrewrite.dashboard.compatibility.domain.AnalysisStatus;
import com.snykrewrite.dashboard.compatibility.domain.CompatibilityAnalysis;
import com.snykrewrite.dashboard.compatibility.domain.CompatibilityAnalysisRepository;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContextFactory;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityEngine;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Use cases around compatibility analyses: request (idempotent while one is in flight), run asynchronously on a
 * bounded pool, read results. Orchestrates; all analysis logic lives in the engine.
 */
@Service
public class CompatibilityAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(CompatibilityAnalysisService.class);

    private final CompatibilityAnalysisRepository analyses;
    private final CompatibilityFindingStore findings;
    private final PackageCatalog packages;
    private final ProjectService projects;
    private final AnalysisContextFactory contexts;
    private final CompatibilityEngine engine;
    private final TransactionTemplate tx;
    private final TaskExecutor executor;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public CompatibilityAnalysisService(CompatibilityAnalysisRepository analyses, CompatibilityFindingStore findings,
                                        PackageCatalog packages, ProjectService projects,
                                        AnalysisContextFactory contexts, CompatibilityEngine engine,
                                        TransactionTemplate tx, @Qualifier("analysisExecutor") TaskExecutor executor,
                                        JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.analyses = analyses;
        this.findings = findings;
        this.packages = packages;
        this.projects = projects;
        this.contexts = contexts;
        this.engine = engine;
        this.tx = tx;
        this.executor = executor;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    public record AnalysisView(long id, long projectId, String packageName, String fromVersion, String toVersion,
                               String status, String verdict, String confidence, Integer projectJavaRelease,
                               Integer requiredJavaRelease, Map<String, Object> findingsBySeverity,
                               Instant requestedAt, Instant completedAt, String errorMessage,
                               Integer plannedJavaRelease) {
    }

    public record AnalysisDetail(AnalysisView analysis, Map<String, Object> summary,
                                 List<CompatibilityFindingStore.StoredFinding> findings) {
    }

    /** Returns the in-flight or (unless {@code force}) completed analysis for the same upgrade instead of a duplicate. */
    public AnalysisView request(long projectId, PackageCoordinate pkg, String from, String to, boolean force) {
        if (!pkg.isMaven()) {
            throw new DomainRuleViolationException("Compatibility analysis supports Maven/Gradle (JVM) packages only.");
        }
        projects.get(projectId);
        long packageId = packages.resolveId(pkg);
        Optional<CompatibilityAnalysis> existing = analyses
                .findFirstByProjectIdAndPackageIdAndFromVersionAndToVersionOrderByRequestedAtDesc(projectId, packageId, from, to);
        if (existing.isPresent() && (existing.get().getStatus().isActive()
                || !force && existing.get().getStatus() == AnalysisStatus.COMPLETED)) {
            return view(existing.get());
        }
        CompatibilityAnalysis created = tx.execute(s ->
                analyses.save(CompatibilityAnalysis.request(projectId, packageId, from, to, clock.instant())));
        submit(created.getId());
        return view(created);
    }

    /** Queues an analysis for every upgrade in the project's current plan. */
    public List<AnalysisView> requestPlan(long projectId, boolean force) {
        record PlanRow(String ecosystem, String namespace, String name, String from, String to) {
        }
        List<PlanRow> plan = jdbc.sql("""
                        WITH latest AS (
                            SELECT id FROM scan_snapshot WHERE project_id = ? AND covers_dependencies
                            ORDER BY scanned_at DESC, id DESC LIMIT 1)
                        SELECT DISTINCT p.ecosystem, p.namespace, p.name, u.current_version, u.target_version
                        FROM upgrade_recommendation u
                        JOIN latest l ON l.id = u.snapshot_id
                        JOIN software_package p ON p.id = u.package_id
                        WHERE u.target_version IS NOT NULL AND p.ecosystem = 'maven'
                        """)
                .param(projectId)
                .query((rs, n) -> new PlanRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)))
                .list();
        return plan.stream()
                .filter(r -> !r.from().equals(r.to()))
                .map(r -> request(projectId, new PackageCoordinate(r.ecosystem(), r.namespace(), r.name()), r.from(), r.to(), force))
                .toList();
    }

    public AnalysisDetail detail(long id) {
        CompatibilityAnalysis a = analyses.findById(id).orElseThrow(() -> new ResourceNotFoundException("Analysis", id));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = json.readValue(a.getSummaryJson(), Map.class);
        Integer planned = projects.get(a.getProjectId()).plannedJavaRelease();
        return new AnalysisDetail(view(a), summary, PlannedJava.apply(findings.findByAnalysis(id), planned));
    }

    public List<AnalysisView> forProject(long projectId) {
        Integer planned = projects.get(projectId).plannedJavaRelease();
        return analyses.findTop200ByProjectIdOrderByRequestedAtDesc(projectId).stream().map(a -> view(a, planned)).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        Integer failed = tx.execute(s -> analyses.failInterrupted(clock.instant()));
        if (failed != null && failed > 0) {
            log.warn("Marked {} interrupted analyses as failed", failed);
        }
        pump();
    }

    /** Analyses handed to the executor and not finished yet: the queue in memory is bounded, the table is not. */
    private final java.util.Set<Long> inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Feeds queued analyses to the bounded executor as it has room. A full executor leaves the rest QUEUED in the
     * table for the next round - never an error, never a failed startup (2,000 queued checks are normal).
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 20_000, initialDelay = 20_000)
    void pump() {
        if (inFlight.size() >= 200) {
            return;
        }
        for (CompatibilityAnalysis a : analyses.findByStatusOrderByRequestedAtAsc(AnalysisStatus.QUEUED)) {
            if (inFlight.size() >= 400) {
                return;
            }
            if (!inFlight.contains(a.getId()) && !submit(a.getId())) {
                return;
            }
        }
    }

    private boolean submit(long id) {
        if (!inFlight.add(id)) {
            return true;
        }
        try {
            executor.execute(() -> {
                try {
                    process(id);
                } finally {
                    inFlight.remove(id);
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            inFlight.remove(id);
            return false; // stays QUEUED; pump() submits it when there is room
        }
    }

    void process(long analysisId) {
        CompatibilityAnalysis analysis;
        try {
            analysis = tx.execute(s -> {
                CompatibilityAnalysis a = analyses.findById(analysisId).orElseThrow();
                a.start(clock.instant());
                return a;
            });
        } catch (RuntimeException e) {
            log.warn("Analysis {} could not start: {}", analysisId, e.getMessage());
            return;
        }
        try {
            Project project = projects.get(analysis.getProjectId());
            PackageCoordinate pkg = packages.get(analysis.getPackageId());
            AnalysisContext context = contexts.create(pkg, analysis.getFromVersion(), analysis.getToVersion(),
                    projects.locateWorkspace(project), project.getJavaRelease());
            CompatibilityEngine.Result result = engine.run(context);
            String summary = json.writeValueAsString(result.summary());
            tx.executeWithoutResult(s -> {
                CompatibilityAnalysis a = analyses.findById(analysisId).orElseThrow();
                a.complete(result.verdict(), result.projectJavaRelease(), result.requiredJavaRelease(), summary,
                        clock.instant());
                findings.saveAll(analysisId, result.findings());
            });
            if (result.projectJavaRelease() != null) {
                projects.recordDetectedJavaRelease(project.getId(), result.projectJavaRelease());
            }
            log.info("Analysis {} {} {} -> {}: {}", analysisId, pkg, analysis.getFromVersion(),
                    analysis.getToVersion(), result.verdict());
        } catch (RuntimeException e) {
            log.warn("Analysis {} failed", analysisId, e);
            tx.executeWithoutResult(s -> analyses.findById(analysisId).ifPresent(a -> a.fail(e.getMessage(), clock.instant())));
        }
    }

    private AnalysisView view(CompatibilityAnalysis a) {
        return view(a, projects.get(a.getProjectId()).plannedJavaRelease());
    }

    /** Verdict and counts as they stand against the Java release the plan moves the repository to. */
    private AnalysisView view(CompatibilityAnalysis a, Integer planned) {
        PackageCoordinate pkg = packages.get(a.getPackageId());
        Map<?, ?> summary = json.readValue(a.getSummaryJson(), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> bySeverity = summary.get("findingsBySeverity") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        String verdict = a.getVerdict() == null ? null : a.getVerdict().name();
        if ("BREAKING".equals(verdict) && PlannedJava.satisfies(planned, a.getRequiredJavaRelease())) {
            List<CompatibilityFindingStore.StoredFinding> adjusted = PlannedJava.apply(findings.findByAnalysis(a.getId()), planned);
            verdict = PlannedJava.verdict(verdict, adjusted);
            Map<String, Object> counts = new java.util.LinkedHashMap<>();
            adjusted.forEach(f -> counts.merge(f.severity(), 1, (x, y) -> ((Integer) x) + ((Integer) y)));
            bySeverity = counts;
        }
        return new AnalysisView(a.getId(), a.getProjectId(), pkg.displayName(), a.getFromVersion(), a.getToVersion(),
                a.getStatus().name(), verdict,
                summary.get("confidence") == null ? null : summary.get("confidence").toString(),
                a.getProjectJavaRelease(), a.getRequiredJavaRelease(), bySeverity, a.getRequestedAt(),
                a.getCompletedAt(), a.getErrorMessage(), planned);
    }
}
