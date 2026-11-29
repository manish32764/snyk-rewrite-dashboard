package com.snykrewrite.dashboard.portfolio;

import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.List;

/**
 * Filter shared by every portfolio view, so the KPI strip, the table and the charts always agree.
 *
 * @param search      substring of the project slug
 * @param projectIds  restrict to these projects (the multi-project "compare" view)
 * @param buildTool   MAVEN / GRADLE
 * @param minSeverity only projects with at least one open issue of this severity or worse
 */
public record PortfolioFilter(String search, List<Long> projectIds, BuildTool buildTool, Severity minSeverity) {

    public PortfolioFilter {
        projectIds = projectIds == null ? List.of() : List.copyOf(projectIds);
        search = search == null || search.isBlank() ? null : search.trim();
    }

    public static PortfolioFilter none() {
        return new PortfolioFilter(null, List.of(), null, null);
    }
}
