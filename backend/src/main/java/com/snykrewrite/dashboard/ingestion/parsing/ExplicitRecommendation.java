package com.snykrewrite.dashboard.ingestion.parsing;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

/**
 * An upgrade the report itself recommends (e.g. an "Upgrade Plan" sheet). When a report has none,
 * recommendations are derived from the findings instead.
 */
public record ExplicitRecommendation(
        String projectKey,
        String module,
        PackageCoordinate pkg,
        String currentVersion,
        String targetVersion,
        Boolean direct,
        String introducedThrough) {

    public ExplicitRecommendation withProjectKey(String key) {
        return new ExplicitRecommendation(key, module, pkg, currentVersion, targetVersion, direct, introducedThrough);
    }
}
