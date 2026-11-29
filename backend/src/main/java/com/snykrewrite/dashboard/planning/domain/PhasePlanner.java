package com.snykrewrite.dashboard.planning.domain;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits work items into phases of bounded effort.
 * <p>
 * For knapsack strategies each phase is an exact 0/1 knapsack solved by dynamic programming:
 * {@code best[c]} = the maximum value achievable with capacity {@code c} using the items seen so far, filled
 * item by item from high capacity to low so each item is used at most once; a keep-table reconstructs the
 * chosen set. The chosen items are removed and the next phase is solved on what remains
 * (sequentially optimal - each phase removes the most risk its capacity allows).
 * <p>
 * Items costlier than a whole phase get a phase of their own rather than being dropped. Deferred items (e.g.
 * breaking upgrades the team chose to postpone) are only scheduled after all others.
 * <p>
 * Precedence: an item is eligible for a phase only once all of its prerequisites (that are part of the plan) were
 * scheduled in an earlier phase - e.g. "latest Spring Boot 2.7" lands before "Spring Boot 3".
 */
public final class PhasePlanner {

    public record Phase(int number, List<WorkItem> items, int cost, int value, SeverityCounts fixes) {
    }

    public record Plan(List<Phase> phases, List<WorkItem> unscheduled) {
    }

    public Plan plan(List<WorkItem> items, int capacity, int maxPhases, Strategy strategy, List<WorkItem> deferred) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        List<Phase> phases = new ArrayList<>();
        Set<String> planned = new HashSet<>();
        items.forEach(w -> planned.add(w.id()));
        deferred.forEach(w -> planned.add(w.id()));
        Set<String> done = new HashSet<>();
        List<WorkItem> remaining = new ArrayList<>(items);
        schedule(remaining, capacity, maxPhases, strategy, phases, planned, done);
        List<WorkItem> later = new ArrayList<>(deferred);
        schedule(later, capacity, maxPhases, strategy, phases, planned, done);
        List<WorkItem> unscheduled = new ArrayList<>(remaining);
        unscheduled.addAll(later);
        return new Plan(phases, unscheduled);
    }

    private void schedule(List<WorkItem> remaining, int capacity, int maxPhases, Strategy strategy, List<Phase> phases,
                          Set<String> planned, Set<String> done) {
        while (!remaining.isEmpty() && phases.size() < maxPhases) {
            List<WorkItem> eligible = remaining.stream()
                    .filter(w -> w.prerequisites().stream().allMatch(p -> done.contains(p) || !planned.contains(p)))
                    .toList();
            if (eligible.isEmpty()) {
                eligible = remaining; // unsatisfiable (cyclic) prerequisites must not stall the plan
            }
            List<WorkItem> chosen = strategy.usesKnapsack()
                    ? knapsack(eligible, capacity, strategy)
                    : greedyByRatio(eligible, capacity, strategy);
            if (chosen.isEmpty()) {
                // Nothing fits: the most valuable oversized item gets its own phase.
                WorkItem big = eligible.stream().max(Comparator.comparingInt(w -> w.value(strategy))).orElseThrow();
                chosen = List.of(big);
            }
            remaining.removeAll(chosen);
            chosen.forEach(w -> done.add(w.id()));
            phases.add(phase(phases.size() + 1, chosen, strategy));
        }
    }

    /** Exact 0/1 knapsack, O(n * capacity) time. Ties prefer cheaper sets (fewer points spent). */
    static List<WorkItem> knapsack(List<WorkItem> items, int capacity, Strategy strategy) {
        int n = items.size();
        long[] best = new long[capacity + 1];
        boolean[][] keep = new boolean[n][capacity + 1];
        for (int i = 0; i < n; i++) {
            WorkItem item = items.get(i);
            int w = item.cost();
            long v = item.value(strategy);
            if (w > capacity || v <= 0) {
                continue;
            }
            for (int c = capacity; c >= w; c--) {
                long candidate = best[c - w] + v;
                if (candidate > best[c]) {
                    best[c] = candidate;
                    keep[i][c] = true;
                }
            }
        }
        List<WorkItem> chosen = new ArrayList<>();
        int c = capacity;
        for (int i = n - 1; i >= 0 && c > 0; i--) {
            if (keep[i][c]) {
                chosen.add(items.get(i));
                c -= items.get(i).cost();
            }
        }
        return chosen;
    }

    static List<WorkItem> greedyByRatio(List<WorkItem> items, int capacity, Strategy strategy) {
        List<WorkItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingDouble((WorkItem w) -> -(double) w.value(strategy) / w.cost())
                .thenComparing(WorkItem::id));
        List<WorkItem> chosen = new ArrayList<>();
        int left = capacity;
        for (WorkItem w : sorted) {
            if (w.cost() <= left && w.value(strategy) > 0) {
                chosen.add(w);
                left -= w.cost();
            }
        }
        return chosen;
    }

    private static Phase phase(int number, List<WorkItem> chosen, Strategy strategy) {
        List<WorkItem> ordered = new ArrayList<>(chosen);
        ordered.sort(Comparator.comparing(WorkItem::projectSlug).thenComparingInt(w -> -w.value(strategy)));
        SeverityCounts fixes = ordered.stream().map(WorkItem::fixes).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
        return new Phase(number, ordered, ordered.stream().mapToInt(WorkItem::cost).sum(),
                ordered.stream().mapToInt(w -> w.value(strategy)).sum(), fixes);
    }
}
