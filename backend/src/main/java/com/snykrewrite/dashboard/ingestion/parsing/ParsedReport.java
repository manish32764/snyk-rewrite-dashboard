package com.snykrewrite.dashboard.ingestion.parsing;

import com.snykrewrite.dashboard.findings.domain.IssueType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Result of parsing one file. All findings have a resolved {@code projectKey}.
 *
 * @param scopes     per project, which issue types the file covers - even when it lists no findings of that type.
 *                   This is what lets a clean re-scan resolve previously open issues.
 * @param buildTools build tool per project key, when the report says so
 * @param reportedAt when the scan ran, if the file records it (else the upload time is used)
 */
public record ParsedReport(
        ReportFormat format,
        List<NormalizedFinding> findings,
        List<ExplicitRecommendation> recommendations,
        Map<String, Set<IssueType>> scopes,
        Map<String, String> buildTools,
        List<String> warnings,
        Instant reportedAt) {

    public ParsedReport {
        findings = List.copyOf(findings);
        recommendations = List.copyOf(recommendations);
        scopes = Map.copyOf(scopes);
        buildTools = Map.copyOf(buildTools);
        warnings = List.copyOf(warnings);
    }
}
