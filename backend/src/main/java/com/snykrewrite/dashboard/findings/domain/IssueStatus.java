package com.snykrewrite.dashboard.findings.domain;

/**
 * Lifecycle: OPEN when observed; RESOLVED when a later snapshot of the same scope no longer contains it;
 * back to OPEN if it reappears. IGNORED is a user decision that survives re-scans.
 */
public enum IssueStatus {
    OPEN, RESOLVED, IGNORED
}
