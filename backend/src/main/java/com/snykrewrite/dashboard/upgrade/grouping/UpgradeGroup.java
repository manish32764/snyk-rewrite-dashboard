package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

import java.util.List;
import java.util.Objects;

/**
 * One change a developer makes in one repository's build that fixes a set of vulnerable jars - phrased as the
 * solution ("Upgrade Spring Boot to 2.7.18"), with the jars it fixes as members.
 *
 * @param lead         the coordinate the developer edits (Boot parent, train BOM, direct dependency, pinned jar)
 * @param action       the solution in one sentence
 * @param how          the concrete build-file change
 * @param prerequisite id of the group that should land first (e.g. latest 2.7.x before moving to Boot 3)
 * @param requiredJava minimum Java release of the versions this group moves to, null when unknown/unchanged
 * @param jakarta      the change crosses the {@code javax.*} → {@code jakarta.*} namespace move
 * @param notes        anything a reviewer must know (renamed artifacts, assumptions)
 * @param issueIds     the open issues this change fixes (issue identity survives version changes, so tracking
 *                     knows the change landed when these are gone)
 */
public record UpgradeGroup(
        String id,
        Kind kind,
        Step step,
        String lead,
        String fromVersion,
        String toVersion,
        String action,
        String how,
        List<Member> members,
        SeverityCounts fixes,
        String prerequisite,
        Integer requiredJava,
        boolean jakarta,
        List<String> notes,
        List<Long> issueIds) {

    /** How the fix is delivered, most preferred first. */
    public enum Kind {
        /** Bump the Spring Boot parent / BOM: every Boot-managed jar moves with it. */
        SPRING_BOOT,
        /** Override one Boot-managed version via its Boot property, staying on the Boot line. */
        BOOT_PROPERTY,
        /** Move a whole release train (one version property or BOM import). */
        RELEASE_TRAIN,
        /** Upgrade a jar the repository declares itself. */
        DIRECT,
        /** Upgrade the direct dependency that pulls the vulnerable transitive jars in. */
        PARENT_UPGRADE,
        /** Last resort: pin the transitive jar in dependencyManagement because no parent release fixes it. */
        VERSION_PIN
    }

    /** IN_LINE stays on the current major line; NEXT_MAJOR is a migration that follows it. */
    public enum Step { IN_LINE, NEXT_MAJOR }

    /**
     * @param toVersion version the jar ends up at; null when it moves with its parent and the exact version is not
     *                  known up front
     * @param via       for transitive jars: the direct dependency that brings them in
     */
    public record Member(String packageName, String fromVersion, String toVersion, boolean direct, String via,
                         SeverityCounts fixes) {
    }

    public UpgradeGroup {
        Objects.requireNonNull(id);
        Objects.requireNonNull(kind);
        members = List.copyOf(members);
        notes = List.copyOf(notes);
        issueIds = issueIds == null ? List.of() : List.copyOf(issueIds);
    }
}
