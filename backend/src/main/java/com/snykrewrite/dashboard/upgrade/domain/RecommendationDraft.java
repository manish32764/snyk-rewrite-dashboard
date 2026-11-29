package com.snykrewrite.dashboard.upgrade.domain;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

/** One "move package P in module M from version A to version B" row, before persistence. */
public record RecommendationDraft(
        String module,
        PackageCoordinate pkg,
        String currentVersion,
        String targetVersion,
        Boolean direct,
        String introducedThrough,
        SeverityCounts severities,
        boolean majorVersionJump) {
}
