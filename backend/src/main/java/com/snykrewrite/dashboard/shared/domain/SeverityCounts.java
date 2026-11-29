package com.snykrewrite.dashboard.shared.domain;

import java.util.Collection;

/** Immutable value object: number of issues per severity. Supports arithmetic for deltas. */
public record SeverityCounts(int critical, int high, int medium, int low) {

    public static final SeverityCounts ZERO = new SeverityCounts(0, 0, 0, 0);

    public static SeverityCounts of(Collection<Severity> severities) {
        int c = 0;
        int h = 0;
        int m = 0;
        int l = 0;
        for (Severity s : severities) {
            switch (s) {
                case CRITICAL -> c++;
                case HIGH -> h++;
                case MEDIUM -> m++;
                case LOW -> l++;
            }
        }
        return new SeverityCounts(c, h, m, l);
    }

    public int total() {
        return critical + high + medium + low;
    }

    public int weightedScore() {
        return critical * Severity.CRITICAL.weight() + high * Severity.HIGH.weight()
                + medium * Severity.MEDIUM.weight() + low * Severity.LOW.weight();
    }

    public SeverityCounts plus(SeverityCounts other) {
        return new SeverityCounts(critical + other.critical, high + other.high,
                medium + other.medium, low + other.low);
    }

    /** {@code this - other}; negative components mean "fewer than before". */
    public SeverityCounts minus(SeverityCounts other) {
        return new SeverityCounts(critical - other.critical, high - other.high,
                medium - other.medium, low - other.low);
    }
}
