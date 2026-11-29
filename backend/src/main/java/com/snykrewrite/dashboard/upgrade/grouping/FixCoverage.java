package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;

import java.util.List;

/**
 * "Is this vulnerability gone at version V?" from the scanner's fixed-in list.
 * <p>
 * Fixed-in lists name one release per maintained line ({@code 5.7.13, 5.8.15, 6.2.7}). V is fixed when the list has
 * an entry on V's own {@code major.minor} line and V is at or above it, or when V's line is newer than every listed
 * line. A line older than the newest listed line but without an entry (e.g. 6.0 above) never received the fix.
 * Without a list, the scanner's single recommended version is the threshold.
 */
public final class FixCoverage {

    private FixCoverage() {
    }

    public static boolean fixedAt(VulnerableIssue issue, String version) {
        if (version == null || version.isBlank()) {
            return false;
        }
        ArtifactVersion v = ArtifactVersion.of(version);
        if (!issue.fixedVersions().isEmpty()) {
            List<ArtifactVersion> fixed = issue.fixedVersions().stream().map(ArtifactVersion::of).sorted().toList();
            for (ArtifactVersion f : fixed) {
                if (f.sameLine(v)) {
                    return v.compareTo(f) >= 0;
                }
            }
            return v.compareLine(fixed.getLast()) > 0;
        }
        String recommended = issue.recommendedVersion();
        return recommended != null && !recommended.isBlank() && v.compareTo(ArtifactVersion.of(recommended)) >= 0;
    }

    /** Fixed by moving the direct dependency that pulls the jar in to {@code parentVersion}. */
    public static boolean fixedByParentAt(VulnerableIssue issue, String parentVersion) {
        return issue.hasParentFix() && parentVersion != null
                && ArtifactVersion.of(parentVersion).compareTo(ArtifactVersion.of(issue.parentFixVersion())) >= 0;
    }
}
