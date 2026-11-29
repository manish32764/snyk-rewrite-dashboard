package com.snykrewrite.dashboard.planning.domain;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PhasePlannerTest {

    private static WorkItem item(String id, int cost, int critical, int high) {
        return new WorkItem(id, 1, "acme/app", WorkItem.Kind.UPGRADE, id, "g:" + id, "1", "2", 1,
                new SeverityCounts(critical, high, 0, 0), cost, null, null, List.of());
    }

    @Test
    void knapsackBeatsGreedyWhenTheBestRatioItemWastesCapacity() {
        // capacity 10: greedy-by-ratio takes A (ratio 6) and then nothing fits well; optimum is B + C.
        WorkItem a = item("A", 6, 3, 1);  // value 35
        WorkItem b = item("B", 5, 2, 1);  // value 25
        WorkItem c = item("C", 5, 2, 1);  // value 25
        List<WorkItem> chosen = PhasePlanner.knapsack(List.of(a, b, c), 10, Strategy.BALANCED);
        assertThat(chosen).containsExactlyInAnyOrder(b, c);
        assertThat(PhasePlanner.greedyByRatio(List.of(a, b, c), 10, Strategy.BALANCED)).containsExactly(a);
    }

    @Test
    void everyItemIsScheduledAndPhasesRespectCapacity() {
        List<WorkItem> items = List.of(item("A", 3, 1, 0), item("B", 4, 0, 2), item("C", 2, 0, 1),
                item("D", 6, 1, 1), item("E", 1, 0, 1));
        PhasePlanner.Plan plan = new PhasePlanner().plan(items, 6, 50, Strategy.BALANCED, List.of());
        assertThat(plan.unscheduled()).isEmpty();
        assertThat(plan.phases()).allSatisfy(p -> assertThat(p.cost()).isLessThanOrEqualTo(6));
        assertThat(plan.phases().stream().mapToInt(p -> p.items().size()).sum()).isEqualTo(items.size());
        // phase values never increase: the most valuable work goes first
        for (int i = 1; i < plan.phases().size(); i++) {
            assertThat(plan.phases().get(i).value()).isLessThanOrEqualTo(plan.phases().get(i - 1).value());
        }
    }

    @Test
    void oversizedItemsGetTheirOwnPhaseAndDeferredItemsGoLast() {
        WorkItem huge = item("HUGE", 15, 5, 0);
        WorkItem small = item("S", 2, 0, 1);
        WorkItem breaking = item("BRK", 2, 3, 0);
        PhasePlanner.Plan plan = new PhasePlanner().plan(List.of(huge, small), 10, 50, Strategy.BALANCED, List.of(breaking));
        assertThat(plan.phases()).hasSize(3);
        assertThat(plan.phases().getLast().items()).containsExactly(breaking);
        assertThat(plan.phases()).anySatisfy(p -> assertThat(p.items()).containsExactly(huge));
    }

    @Test
    void criticalFirstPrefersOneCriticalOverManyHighs() {
        WorkItem critical = item("CRIT", 5, 1, 0);
        WorkItem highs = item("HIGHS", 5, 0, 3);
        assertThat(PhasePlanner.knapsack(List.of(critical, highs), 5, Strategy.CRITICAL_FIRST)).containsExactly(critical);
        assertThat(PhasePlanner.knapsack(List.of(critical, highs), 5, Strategy.BALANCED)).containsExactly(highs);
    }

    @Test
    void effortModelExplainsItsEstimate() {
        EffortModel.Estimate e = EffortModel.upgrade(new EffortModel.UpgradeFacts("BREAKING", "COMPLETED", 3, 0, true, true, false, 1));
        assertThat(e.cost()).isEqualTo(5 + 3 + 2 + 5);
        assertThat(e.reasons()).hasSize(4);
        assertThat(EffortModel.upgrade(new EffortModel.UpgradeFacts("COMPATIBLE", "COMPLETED", 0, 0, false, false, false, 1)).cost()).isEqualTo(1);
    }

    @Test
    void prerequisitesLandInAnEarlierPhase() {
        WorkItem line = item("boot-2.7", 3, 0, 1);    // value 5
        WorkItem major = new WorkItem("boot-3", 1, "acme/app", WorkItem.Kind.UPGRADE, "boot-3", "g:boot", "2.7", "3.5", 1,
                new SeverityCounts(5, 0, 0, 0), 3, null, null, List.of(), WorkItem.Solution.NONE, List.of("boot-2.7"));
        var plan = new PhasePlanner().plan(List.of(major, line), 10, 10, Strategy.BALANCED, List.of());
        // Both fit in one phase by capacity, but Boot 3 must wait for the 2.7 step.
        org.assertj.core.api.Assertions.assertThat(plan.phases()).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(plan.phases().get(0).items()).containsExactly(line);
        org.assertj.core.api.Assertions.assertThat(plan.phases().get(1).items()).containsExactly(major);
    }
}
