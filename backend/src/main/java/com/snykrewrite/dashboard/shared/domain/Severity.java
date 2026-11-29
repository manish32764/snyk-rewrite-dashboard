package com.snykrewrite.dashboard.shared.domain;

import java.util.Locale;
import java.util.Optional;

/** Normalised severity scale. Every source vocabulary is mapped onto these four values. */
public enum Severity {
    CRITICAL, HIGH, MEDIUM, LOW;

    /**
     * Lenient mapping from the vocabularies seen in Snyk CLI JSON, SARIF, OSV and spreadsheets.
     *
     * @return empty when the text carries no recognisable severity
     */
    public static Optional<Severity> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "critical", "crit", "c" -> Optional.of(CRITICAL);
            case "high", "h", "error", "important" -> Optional.of(HIGH);
            case "medium", "moderate", "m", "warning", "med" -> Optional.of(MEDIUM);
            case "low", "l", "note", "info", "informational" -> Optional.of(LOW);
            default -> Optional.empty();
        };
    }

    /** CVSS v3/v4 qualitative rating. */
    public static Severity fromCvss(double score) {
        if (score >= 9.0) {
            return CRITICAL;
        }
        if (score >= 7.0) {
            return HIGH;
        }
        if (score >= 4.0) {
            return MEDIUM;
        }
        return LOW;
    }

    /** Weight used to rank risk; deliberately super-linear so one critical outweighs several mediums. */
    public int weight() {
        return switch (this) {
            case CRITICAL -> 10;
            case HIGH -> 5;
            case MEDIUM -> 2;
            case LOW -> 1;
        };
    }
}
