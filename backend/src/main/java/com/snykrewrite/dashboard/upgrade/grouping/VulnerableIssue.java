package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.List;
import java.util.Objects;

/**
 * One open vulnerability on one installed jar, with every fact a scanner gave about how it can be fixed.
 *
 * @param fixedVersions        releases of the vulnerable jar that contain the fix, one per maintained line
 *                             (e.g. {@code 5.7.13, 5.8.15, 6.2.7})
 * @param recommendedVersion   the scanner's single suggestion for the jar itself, if any
 * @param introducedThrough    the direct dependency that pulls the jar in ({@code group:artifact}), null when direct
 * @param introducedThroughVersion version of that direct dependency today
 * @param parentFixVersion     the version of {@code introducedThrough} that brings a fixed jar (the scanner's
 *                             upgrade path), null when no release of the direct dependency fixes it
 */
public record VulnerableIssue(
        long issueId,
        Severity severity,
        List<String> fixedVersions,
        String recommendedVersion,
        String introducedThrough,
        String introducedThroughVersion,
        String parentFixVersion) {

    public VulnerableIssue {
        Objects.requireNonNull(severity);
        // Reports write "none listed" and similar where there is no fix. Text without a digit is not a version: read
        // as one, it sorts below every release and makes any upgrade look like the fix.
        fixedVersions = fixedVersions == null ? List.of()
                : fixedVersions.stream().filter(Objects::nonNull).map(String::trim).filter(VulnerableIssue::isVersion).toList();
        recommendedVersion = isVersion(recommendedVersion) ? recommendedVersion.trim() : null;
        parentFixVersion = isVersion(parentFixVersion) ? parentFixVersion.trim() : null;
    }

    private static boolean isVersion(String text) {
        return text != null && text.chars().anyMatch(Character::isDigit);
    }

    /** Whether any fix is known for the jar itself (as opposed to only through its parent). */
    public boolean hasOwnFix() {
        return !fixedVersions.isEmpty() || recommendedVersion != null && !recommendedVersion.isBlank();
    }

    public boolean hasParentFix() {
        return introducedThrough != null && parentFixVersion != null && !parentFixVersion.isBlank();
    }

    public boolean fixable() {
        return hasOwnFix() || hasParentFix();
    }
}
