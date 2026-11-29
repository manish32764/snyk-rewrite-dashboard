package com.snykrewrite.dashboard.planning.tracking;

/**
 * Lifecycle of a planned item. PLANNED -&gt; IN_PROGRESS -&gt; DONE, or SKIPPED (a conscious decision not to do it).
 * A scan can move PLANNED/IN_PROGRESS to DONE (vulnerabilities gone) and a scan-confirmed DONE back to PLANNED
 * (they came back). Manual DONE and SKIPPED are never overridden by scans.
 */
public enum ItemStatus {
    PLANNED, IN_PROGRESS, DONE, SKIPPED;

    public boolean isClosed() {
        return this == DONE || this == SKIPPED;
    }
}
