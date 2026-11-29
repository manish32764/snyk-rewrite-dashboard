package com.snykrewrite.dashboard.planning.domain;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

import java.util.List;
import java.util.Objects;

/**
 * One schedulable unit of remediation work in one repository: a grouped upgrade (a Spring Boot bump, a release
 * train, a parent upgrade, a Java migration - one change in practice) or a group of source-code findings of the
 * same rule.
 *
 * @param title         the solution in one sentence ("Upgrade Spring Boot to 2.7.18 - fixes 9 jars")
 * @param packageName   the coordinate the developer edits (or the rule id for code fixes)
 * @param cost          effort points from {@link EffortModel}; always at least 1
 * @param reasons       human-readable reasons behind the cost, shown next to the item
 * @param solution      how the change is made and which jars it fixes; {@link Solution#NONE} for code fixes
 * @param prerequisites ids of items that must land in an earlier phase (e.g. Boot 2.7 before Boot 3)
 */
public record WorkItem(
        String id,
        long projectId,
        String projectSlug,
        Kind kind,
        String title,
        String packageName,
        String fromVersion,
        String toVersion,
        int modules,
        SeverityCounts fixes,
        int cost,
        String verdict,
        Long analysisId,
        List<String> reasons,
        Solution solution,
        List<String> prerequisites) {

    public enum Kind { UPGRADE, CODE_FIX }

    /**
     * @param type         SPRING_BOOT, BOOT_PROPERTY, RELEASE_TRAIN, DIRECT, PARENT_UPGRADE, VERSION_PIN or JAVA_MIGRATION
     * @param how          the build-file change(s)
     * @param members      the vulnerable jars this change fixes
     * @param requiredJava minimum Java release after the change, when known
     * @param issueIds     open issues the change fixes; tracking marks the item done when they are gone
     */
    public record Solution(String type, String step, String how, List<Member> members, List<String> notes,
                           Integer requiredJava, boolean jakarta, List<Long> issueIds) {

        public static final Solution NONE = new Solution(null, null, null, List.of(), List.of(), null, false, List.of());

        public Solution {
            members = members == null ? List.of() : List.copyOf(members);
            notes = notes == null ? List.of() : List.copyOf(notes);
            issueIds = issueIds == null ? List.of() : List.copyOf(issueIds);
        }
    }

    /** A vulnerable jar fixed by the item; {@code toVersion} is null when it moves with its parent. */
    public record Member(String packageName, String fromVersion, String toVersion, boolean direct, String via,
                         SeverityCounts fixes) {
    }

    public WorkItem {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        Objects.requireNonNull(fixes);
        if (cost < 1) {
            throw new IllegalArgumentException("cost must be >= 1");
        }
        reasons = List.copyOf(reasons);
        solution = solution == null ? Solution.NONE : solution;
        prerequisites = prerequisites == null ? List.of() : List.copyOf(prerequisites);
    }

    /** An item without a grouped solution or prerequisites (code fixes, simple upgrades). */
    public WorkItem(String id, long projectId, String projectSlug, Kind kind, String title, String packageName,
                    String fromVersion, String toVersion, int modules, SeverityCounts fixes, int cost, String verdict,
                    Long analysisId, List<String> reasons) {
        this(id, projectId, projectSlug, kind, title, packageName, fromVersion, toVersion, modules, fixes, cost,
                verdict, analysisId, reasons, Solution.NONE, List.of());
    }

    public int value(Strategy strategy) {
        return strategy.value(fixes);
    }
}
