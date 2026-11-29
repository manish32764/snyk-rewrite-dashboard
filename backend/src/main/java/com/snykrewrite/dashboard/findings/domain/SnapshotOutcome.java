package com.snykrewrite.dashboard.findings.domain;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;

/** What recording one snapshot changed for a project. */
public record SnapshotOutcome(long snapshotId, SeverityCounts observed, int newIssues, int reopened, int resolved) {
}
