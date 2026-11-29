package com.snykrewrite.dashboard.planning.domain;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

/**
 * How the planner values a fix. All strategies schedule every item eventually; they differ in what goes first.
 */
public enum Strategy {
    /** Maximise weighted risk removed per phase (critical 10, high 5, medium 2, low 1) - 0/1 knapsack. */
    BALANCED(10, 5, 2, 1, true),
    /** Criticals dominate everything (one critical outweighs any number of highs in practice) - knapsack. */
    CRITICAL_FIRST(1000, 40, 3, 1, true),
    /** Highest value per effort point first (greedy by ratio): fastest visible progress. */
    QUICK_WINS(10, 5, 2, 1, false);

    private final int critical;
    private final int high;
    private final int medium;
    private final int low;
    private final boolean knapsack;

    Strategy(int critical, int high, int medium, int low, boolean knapsack) {
        this.critical = critical;
        this.high = high;
        this.medium = medium;
        this.low = low;
        this.knapsack = knapsack;
    }

    public int value(SeverityCounts c) {
        return c.critical() * critical + c.high() * high + c.medium() * medium + c.low() * low;
    }

    public boolean usesKnapsack() {
        return knapsack;
    }
}
