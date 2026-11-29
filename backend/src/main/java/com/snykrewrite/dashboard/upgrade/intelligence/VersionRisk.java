package com.snykrewrite.dashboard.upgrade.intelligence;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

import java.time.Instant;
import java.util.List;

/**
 * Known vulnerabilities affecting {@code pkg@version} according to one source.
 *
 * @param advisoryIds deduplicated identifiers (CVE preferred, else the source's id) used to diff two versions
 */
public record VersionRisk(
        PackageCoordinate pkg,
        String version,
        IntelligenceSource source,
        SeverityCounts counts,
        List<String> advisoryIds,
        Instant assessedAt) {

    public VersionRisk {
        advisoryIds = List.copyOf(advisoryIds);
    }
}
