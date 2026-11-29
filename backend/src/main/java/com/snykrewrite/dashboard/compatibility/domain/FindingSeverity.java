package com.snykrewrite.dashboard.compatibility.domain;

public enum FindingSeverity {
    /** Will fail: build error or certain runtime linkage error. */
    BLOCKER,
    /** Likely to fail on some code path; needs a human look. */
    MAJOR,
    MINOR,
    INFO
}
