package com.snykrewrite.dashboard.planning.tracking;

import com.snykrewrite.dashboard.planning.application.RemediationPlanService;
import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanRequest;
import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanView;
import com.snykrewrite.dashboard.planning.tracking.TrackedPlanStore.ItemRow;
import com.snykrewrite.dashboard.planning.tracking.TrackedPlanStore.PlanRow;
import com.snykrewrite.dashboard.planning.tracking.TrackedPlanStore.ProgressRow;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Use cases for tracked plans: save a computed plan, change item status, reconcile with new scans, re-plan the
 * remainder, and report plan-versus-actual progress.
 */
@Service
public class TrackedPlanService {

    private static final Logger log = LoggerFactory.getLogger(TrackedPlanService.class);
    /** Actual risk may trail the plan by this share and still count as on track. */
    private static final double ON_TRACK_TOLERANCE = 0.05;

    private final TrackedPlanStore store;
    private final RemediationPlanService planner;

    public TrackedPlanService(TrackedPlanStore store, RemediationPlanService planner) {
        this.store = store;
        this.planner = planner;
    }

    public record Summary(long id, String name, String status, String strategy, int capacity, List<Long> projectIds,
                          boolean includeCode, boolean deferBreaking, Instant createdAt, Instant lastReconciledAt,
                          Long replacedById, int phases, int currentPhase, int itemsDone, int itemsSkipped,
                          int itemsTotal, int pointsDone, int pointsTotal, SeverityCounts baseline, int baselineRisk,
                          SeverityCounts openNow, int riskNow, int plannedRiskNow, boolean onTrack) {
    }

    public record Item(long id, String itemKey, int phase, long projectId, String projectSlug, String kind, String title,
                       String packageName, String fromVersion, String toVersion, SeverityCounts fixes, int cost,
                       String verdict, Long analysisId, List<String> reasons, ItemStatus status, boolean resolvedByScan,
                       Instant statusChangedAt, com.snykrewrite.dashboard.planning.domain.WorkItem.Solution solution,
                       List<String> prerequisites) {
    }

    public record Phase(int number, int itemsDone, int itemsTotal, int pointsDone, int pointsTotal,
                        int plannedRiskAfter, List<Item> items) {
    }

    public record Detail(Summary summary, List<Phase> phases, List<ProgressRow> progress) {
    }

    @Transactional
    public Summary save(String name, PlanRequest request) {
        if (name == null || name.isBlank()) {
            throw new DomainRuleViolationException("A plan needs a name");
        }
        PlanView plan = planner.plan(request);
        if (plan.phases().isEmpty()) {
            throw new DomainRuleViolationException("Nothing to plan in this scope");
        }
        long id = store.create(name, plan.request(), plan);
        recordProgress(id, "CREATED");
        return summary(store.get(id), store.items(id));
    }

    @Transactional(readOnly = true)
    public List<Summary> list() {
        return store.list().stream().map(p -> summary(p, store.items(p.id()))).toList();
    }

    @Transactional
    public Detail detail(long id) {
        PlanRow plan = store.get(id);
        List<ItemRow> items = store.items(id);
        Map<Integer, List<ItemRow>> byPhase = items.stream()
                .collect(Collectors.groupingBy(ItemRow::phase, TreeMap::new, Collectors.toList()));
        List<Phase> phases = new ArrayList<>();
        int risk = plan.baselineRisk();
        for (Map.Entry<Integer, List<ItemRow>> e : byPhase.entrySet()) {
            List<ItemRow> rows = e.getValue();
            risk -= rows.stream().mapToInt(r -> r.fixes().weightedScore()).sum();
            phases.add(new Phase(e.getKey(),
                    (int) rows.stream().filter(r -> r.status().isClosed()).count(), rows.size(),
                    rows.stream().filter(r -> r.status().isClosed()).mapToInt(ItemRow::cost).sum(),
                    rows.stream().mapToInt(ItemRow::cost).sum(), Math.max(0, risk),
                    rows.stream().map(TrackedPlanService::item).toList()));
        }
        return new Detail(summary(plan, items), phases, store.progress(id));
    }

    @Transactional
    public Summary setStatus(long planId, long itemId, ItemStatus status) {
        store.setStatus(planId, itemId, status);
        recordProgress(planId, "MANUAL");
        return summary(store.get(planId), store.items(planId));
    }

    /** Re-checks an active plan against current scan data. */
    @Transactional
    public Summary refresh(long planId, String trigger) {
        PlanRow plan = store.get(planId);
        if ("ACTIVE".equals(plan.status())) {
            int changed = store.reconcile(planId);
            if (changed > 0 || "REFRESH".equals(trigger)) {
                recordProgress(planId, trigger);
            }
        }
        return summary(store.get(planId), store.items(planId));
    }

    /** Called after every successful report upload: all active plans learn what the new scan resolved. */
    @Transactional
    public void reconcileActivePlans() {
        for (long id : store.activeIds()) {
            int changed = store.reconcile(id);
            if (changed > 0) {
                recordProgress(id, "SCAN");
                log.info("Plan {}: {} item(s) changed status after a new scan", id, changed);
            }
        }
    }

    /** New plan from current data with the same settings for everything still open; the old one is archived. */
    @Transactional
    public Summary replan(long planId) {
        PlanRow old = store.get(planId);
        if (!"ACTIVE".equals(old.status())) {
            throw new DomainRuleViolationException("Only active plans can be re-planned");
        }
        store.reconcile(planId);
        PlanView fresh = planner.plan(old.request());
        if (fresh.phases().isEmpty()) {
            throw new DomainRuleViolationException("Nothing left to plan: every fixable finding in this scope is resolved");
        }
        String name = old.name().replaceAll(" \\(re-plan \\d+\\)$", "") + " (re-plan " + (countReplans(old.name()) + 1) + ")";
        long id = store.create(name, old.request(), fresh);
        store.archive(planId, id);
        recordProgress(id, "CREATED");
        return summary(store.get(id), store.items(id));
    }

    @Transactional
    public void archive(long planId) {
        store.archive(planId, null);
    }

    private void recordProgress(long planId, String trigger) {
        PlanRow plan = store.get(planId);
        List<ItemRow> items = store.items(planId);
        store.recordProgress(planId, trigger,
                (int) items.stream().filter(i -> i.status().isClosed()).count(), items.size(),
                items.stream().filter(i -> i.status().isClosed()).mapToInt(ItemRow::cost).sum(),
                items.stream().mapToInt(ItemRow::cost).sum(), store.openNow(plan.projectIds()));
    }

    private Summary summary(PlanRow plan, List<ItemRow> items) {
        int phases = items.stream().mapToInt(ItemRow::phase).max().orElse(0);
        int currentPhase = items.stream().filter(i -> !i.status().isClosed()).mapToInt(ItemRow::phase).min().orElse(phases + 1);
        // What the plan promised once every phase before the current one is finished.
        int promised = plan.baselineRisk() - items.stream().filter(i -> i.phase() < currentPhase)
                .mapToInt(i -> i.fixes().weightedScore()).sum();
        SeverityCounts open = store.openNow(plan.projectIds());
        int riskNow = open.weightedScore();
        boolean onTrack = riskNow <= Math.max(0, promised) + plan.baselineRisk() * ON_TRACK_TOLERANCE;
        return new Summary(plan.id(), plan.name(), plan.status(), plan.strategy(), plan.capacity(), plan.projectIds(),
                plan.includeCode(), plan.deferBreaking(), plan.createdAt(), plan.lastReconciledAt(), plan.replacedById(),
                phases, Math.min(currentPhase, phases + 1),
                (int) items.stream().filter(i -> i.status() == ItemStatus.DONE).count(),
                (int) items.stream().filter(i -> i.status() == ItemStatus.SKIPPED).count(), items.size(),
                items.stream().filter(i -> i.status().isClosed()).mapToInt(ItemRow::cost).sum(),
                items.stream().mapToInt(ItemRow::cost).sum(), plan.baseline(), plan.baselineRisk(), open, riskNow,
                Math.max(0, promised), onTrack);
    }

    private static Item item(ItemRow r) {
        return new Item(r.id(), r.itemKey(), r.phase(), r.projectId(), r.projectSlug(), r.kind(), r.title(), r.packageName(),
                r.fromVersion(), r.toVersion(), r.fixes(), r.cost(), r.verdict(), r.analysisId(), r.reasons(),
                r.status(), r.resolvedByScan(), r.statusChangedAt(), r.solution(), r.prerequisites());
    }

    private static int countReplans(String name) {
        var m = java.util.regex.Pattern.compile("\\(re-plan (\\d+)\\)$").matcher(name);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }
}
