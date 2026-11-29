package com.snykrewrite.dashboard.findings.domain;

import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Input for recording the state of one project as described by one upload.
 *
 * @param scope issue types the report covered for this project; open issues of these types that the report
 *              does not mention are resolved
 */
public record SnapshotCommand(
        long projectId,
        long reportUploadId,
        Instant scannedAt,
        Set<IssueType> scope,
        List<NormalizedFinding> findings) {

    public SnapshotCommand {
        scope = Set.copyOf(scope);
        findings = List.copyOf(findings);
        if (scope.isEmpty()) {
            throw new IllegalArgumentException("A snapshot must cover at least one issue type");
        }
    }

    public boolean coversDependencies() {
        return scope.contains(IssueType.DEPENDENCY);
    }

    public boolean coversCode() {
        return scope.contains(IssueType.CODE);
    }
}
