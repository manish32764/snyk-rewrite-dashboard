package com.snykrewrite.dashboard.compatibility.domain;

import java.util.Collection;

/** Overall answer for an upgrade. Policy: any blocker is BREAKING, any major is REVIEW, else COMPATIBLE. */
public enum Verdict {
    COMPATIBLE, REVIEW, BREAKING;

    public static Verdict from(Collection<FindingDraft> findings) {
        if (findings.stream().anyMatch(f -> f.severity() == FindingSeverity.BLOCKER)) {
            return BREAKING;
        }
        if (findings.stream().anyMatch(f -> f.severity() == FindingSeverity.MAJOR)) {
            return REVIEW;
        }
        return COMPATIBLE;
    }
}
