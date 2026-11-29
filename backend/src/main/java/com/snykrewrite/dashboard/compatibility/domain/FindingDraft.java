package com.snykrewrite.dashboard.compatibility.domain;

import java.util.Map;
import java.util.Objects;

/** A finding produced by a check, before it is persisted. */
public record FindingDraft(FindingKind kind, FindingSeverity severity, String symbol, String detail, String location,
                           Map<String, Object> evidence) {

    public FindingDraft {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(severity);
        Objects.requireNonNull(symbol);
        Objects.requireNonNull(detail);
        evidence = evidence == null ? Map.of() : Map.copyOf(evidence);
    }

    public static FindingDraft limitation(String step, String detail) {
        return new FindingDraft(FindingKind.ANALYSIS_LIMITATION, FindingSeverity.INFO, step, detail, null, Map.of());
    }
}
