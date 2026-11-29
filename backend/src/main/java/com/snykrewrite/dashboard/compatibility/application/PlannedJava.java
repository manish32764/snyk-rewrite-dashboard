package com.snykrewrite.dashboard.compatibility.application;

import com.snykrewrite.dashboard.compatibility.application.CompatibilityFindingStore.StoredFinding;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Judges a stored analysis against the Java release the team decided to move to. An analysis records "needs Java
 * 17, the project builds with 11" as a blocker; once the plan moves the repository to Java 17 or later that is a
 * prerequisite of the plan, not a reason the upgrade breaks. Findings are re-read, never rewritten in the database,
 * so changing the decision changes the answer.
 */
public final class PlannedJava {

    private PlannedJava() {
    }

    /** Whether a Java-level blocker is satisfied by the planned release. */
    public static boolean satisfies(Integer planned, Integer required) {
        return planned != null && required != null && required <= planned;
    }

    public static List<StoredFinding> apply(List<StoredFinding> findings, Integer planned) {
        if (planned == null) {
            return findings;
        }
        return findings.stream().map(f -> {
            if (!FindingKind.JDK_LEVEL_TOO_HIGH.name().equals(f.kind()) || !"BLOCKER".equals(f.severity())) {
                return f;
            }
            Integer required = number(f.evidence().get("requiredRelease"));
            if (!satisfies(planned, required)) {
                return f;
            }
            Map<String, Object> evidence = new LinkedHashMap<>(f.evidence());
            evidence.put("plannedRelease", planned);
            return new StoredFinding(f.id(), f.kind(), "INFO", "Java " + required + " (planned: " + planned + ")",
                    "Needs Java %s. The repository builds with Java %s today; the upgrade plan moves it to Java %d, so this is covered - land the JDK upgrade before this change."
                            .formatted(required, evidence.get("projectRelease"), planned),
                    f.location(), evidence);
        }).toList();
    }

    /** The verdict once satisfied Java blockers no longer count. */
    public static String verdict(String stored, List<StoredFinding> adjusted) {
        if (!"BREAKING".equals(stored)) {
            return stored;
        }
        if (adjusted.stream().anyMatch(f -> "BLOCKER".equals(f.severity()))) {
            return stored;
        }
        return adjusted.stream().anyMatch(f -> "MAJOR".equals(f.severity())) ? "REVIEW" : "COMPATIBLE";
    }

    private static Integer number(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return value == null ? null : Integer.valueOf(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
