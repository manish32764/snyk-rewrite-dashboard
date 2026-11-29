package com.snykrewrite.dashboard.planning.application;

import com.snykrewrite.dashboard.planning.domain.PhasePlanner;
import com.snykrewrite.dashboard.planning.domain.Strategy;
import com.snykrewrite.dashboard.planning.domain.WorkItem;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Use case: "plan the remediation". Collects the backlog, schedules it into phases with {@link PhasePlanner},
 * and derives the views a team lead needs: risk burn-down, when each repository is done, and what no
 * upgrade can fix.
 */
@Service
@Transactional(readOnly = true)
public class RemediationPlanService {

    private final WorkItemCatalog catalog;
    private final PhasePlanner planner = new PhasePlanner();

    public RemediationPlanService(WorkItemCatalog catalog) {
        this.catalog = catalog;
    }

    public record PlanRequest(List<Long> projectIds, Strategy strategy, int capacity, int maxPhases,
                              boolean includeCode, boolean deferBreaking) {
        public PlanRequest {
            projectIds = projectIds == null ? List.of() : List.copyOf(projectIds);
            strategy = strategy == null ? Strategy.BALANCED : strategy;
            capacity = Math.max(1, Math.min(2_000, capacity));
            maxPhases = Math.max(1, Math.min(200, maxPhases));
        }
    }

    public record PhaseView(int number, int cost, int value, SeverityCounts fixes, SeverityCounts remainingAfter,
                            int remainingRiskAfter, List<String> reposCompleted, List<WorkItem> items) {
    }

    public record RepoView(long projectId, String slug, SeverityCounts openNow, SeverityCounts plannedFixes,
                           SeverityCounts residual, int items, int cost, Integer completedInPhase) {
    }

    public record Totals(SeverityCounts openNow, SeverityCounts plannedFixes, SeverityCounts residual,
                         int riskNow, int riskAfter, int items, int cost, int phases, int repos, int reposCleared,
                         int unscheduled) {
    }

    public record PlanView(PlanRequest request, Totals totals, List<PhaseView> phases, List<RepoView> repositories,
                           List<WorkItem> unscheduled, List<String> assumptions) {
    }

    public PlanView plan(PlanRequest req) {
        List<WorkItem> backlog = new ArrayList<>(catalog.upgrades(req.projectIds()));
        if (req.includeCode()) {
            backlog.addAll(catalog.codeFixes(req.projectIds()));
        }
        List<WorkItem> deferred = req.deferBreaking() ? deferredWithDependents(backlog) : List.of();
        List<WorkItem> now = backlog.stream().filter(w -> !deferred.contains(w)).toList();
        PhasePlanner.Plan plan = planner.plan(now, req.capacity(), req.maxPhases(), req.strategy(), deferred);

        List<CatalogTotals> totals = catalog.openTotals(req.projectIds()).stream()
                .map(t -> new CatalogTotals(t.projectId(), t.slug(), t.open())).toList();
        SeverityCounts openNow = totals.stream().map(CatalogTotals::open).reduce(SeverityCounts.ZERO, SeverityCounts::plus);

        // Per repository: what is planned, and in which phase its last item lands.
        Map<Long, SeverityCounts> plannedByRepo = new HashMap<>();
        Map<Long, Integer> itemsByRepo = new HashMap<>();
        Map<Long, Integer> costByRepo = new HashMap<>();
        Map<Long, Integer> lastPhaseByRepo = new HashMap<>();
        for (PhasePlanner.Phase phase : plan.phases()) {
            for (WorkItem w : phase.items()) {
                plannedByRepo.merge(w.projectId(), w.fixes(), SeverityCounts::plus);
                itemsByRepo.merge(w.projectId(), 1, Integer::sum);
                costByRepo.merge(w.projectId(), w.cost(), Integer::sum);
                lastPhaseByRepo.merge(w.projectId(), phase.number(), Math::max);
            }
        }
        java.util.Set<Long> reposWithUnscheduled = new java.util.HashSet<>();
        plan.unscheduled().forEach(w -> reposWithUnscheduled.add(w.projectId()));

        List<RepoView> repos = totals.stream()
                .map(t -> {
                    SeverityCounts planned = plannedByRepo.getOrDefault(t.projectId(), SeverityCounts.ZERO);
                    Integer done = reposWithUnscheduled.contains(t.projectId()) ? null : lastPhaseByRepo.get(t.projectId());
                    return new RepoView(t.projectId(), t.slug(), t.open(), planned, clamp(t.open().minus(planned)),
                            itemsByRepo.getOrDefault(t.projectId(), 0), costByRepo.getOrDefault(t.projectId(), 0), done);
                })
                .sorted(Comparator.comparing((RepoView r) -> r.completedInPhase() == null ? Integer.MAX_VALUE : r.completedInPhase())
                        .thenComparing(RepoView::slug))
                .toList();

        // Burn-down: open counts after each phase; repositories whose last item is in this phase complete here.
        List<PhaseView> phases = new ArrayList<>();
        SeverityCounts remaining = openNow;
        for (PhasePlanner.Phase phase : plan.phases()) {
            remaining = clamp(remaining.minus(phase.fixes()));
            List<String> completed = repos.stream()
                    .filter(r -> r.completedInPhase() != null && r.completedInPhase() == phase.number())
                    .map(RepoView::slug).toList();
            phases.add(new PhaseView(phase.number(), phase.cost(), phase.value(), phase.fixes(), remaining,
                    remaining.weightedScore(), completed, phase.items()));
        }

        SeverityCounts planned = plannedByRepo.values().stream().reduce(SeverityCounts.ZERO, SeverityCounts::plus);
        int cleared = (int) repos.stream().filter(r -> r.completedInPhase() != null || r.items() == 0 && r.openNow().total() == 0).count();
        Totals t = new Totals(openNow, planned, clamp(openNow.minus(planned)), openNow.weightedScore(), remaining.weightedScore(),
                phases.stream().mapToInt(p -> p.items().size()).sum(), phases.stream().mapToInt(PhaseView::cost).sum(),
                phases.size(), repos.size(), cleared, plan.unscheduled().size());

        List<String> assumptions = List.of(
                "Upgrades are grouped the way teams ship them: one Spring Boot bump for every Boot-managed jar, one version per release train (Spring, Netty, Jackson...), transitive jars fixed by upgrading the direct dependency that pulls them in; pinning a version is the last resort.",
                "Each solution stays on its current major line first; a next-major step is planned only for what the line cannot fix, and always after it.",
                "Upgrades that need a newer Java than the repository uses are one Java-migration item (Java move + those upgrades + javax to jakarta when crossed).",
                "Effort points: verified-compatible upgrade = 1, not analysed = 2, needs review = 3, breaking = 5, plus blockers, major jumps, platform-wide moves and Java migrations.",
                "Each phase is an exact 0/1 knapsack (dynamic programming): the set of items that removes the most weighted risk within the phase capacity.",
                "Risk weights: critical 10, high 5, medium 2, low 1 (critical-first uses 1000/40/3/1).",
                req.includeCode() ? "Source-code findings are grouped by rule per repository." : "Source-code findings are excluded; they remain as residual.",
                "Residual = open issues no planned item fixes (no fixed version yet, or excluded).");
        return new PlanView(req, t, phases, repos, plan.unscheduled(), assumptions);
    }

    /** Breaking items, plus every item that (transitively) needs one of them first. */
    private static List<WorkItem> deferredWithDependents(List<WorkItem> backlog) {
        java.util.Set<String> deferred = new java.util.HashSet<>();
        backlog.stream().filter(w -> "BREAKING".equals(w.verdict())).forEach(w -> deferred.add(w.id()));
        boolean grew = !deferred.isEmpty();
        while (grew) {
            grew = false;
            for (WorkItem w : backlog) {
                if (!deferred.contains(w.id()) && w.prerequisites().stream().anyMatch(deferred::contains)) {
                    deferred.add(w.id());
                    grew = true;
                }
            }
        }
        return backlog.stream().filter(w -> deferred.contains(w.id())).toList();
    }

    private record CatalogTotals(long projectId, String slug, SeverityCounts open) {
    }

    private static SeverityCounts clamp(SeverityCounts c) {
        return new SeverityCounts(Math.max(0, c.critical()), Math.max(0, c.high()), Math.max(0, c.medium()), Math.max(0, c.low()));
    }
}
