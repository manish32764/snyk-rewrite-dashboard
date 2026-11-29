package com.snykrewrite.dashboard.portfolio;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Read-model DTOs returned by the portfolio API. */
public final class PortfolioViews {

    private PortfolioViews() {
    }

    public record Summary(
            int projects,
            int projectsWithCritical,
            SeverityCounts open,
            int openDependency,
            int openCode,
            int resolved,
            double resolutionRate,
            int vulnerablePackages,
            int upgradeCandidates,
            Instant lastScannedAt) {
    }

    public record ProjectRow(
            long id,
            String slug,
            String displayName,
            String buildTool,
            Integer javaRelease,
            SeverityCounts open,
            int openDependency,
            int openCode,
            int resolved,
            int tracked,
            double resolutionRate,
            int riskScore,
            Instant lastScannedAt) {
    }

    public record TrendPoint(LocalDate day, SeverityCounts open, int resolvedThatDay, int newThatDay) {
    }

    public record PackageHotspot(
            long packageId,
            String ecosystem,
            String packageName,
            SeverityCounts open,
            int projectsAffected,
            List<String> versionsInUse,
            String mostCommonTarget,
            boolean majorJumpNeeded) {
    }

    public record SeverityByType(String type, SeverityCounts open) {
    }
}
