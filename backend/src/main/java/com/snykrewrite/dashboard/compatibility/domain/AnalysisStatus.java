package com.snykrewrite.dashboard.compatibility.domain;

public enum AnalysisStatus {
    QUEUED, RUNNING, COMPLETED, FAILED;

    public boolean isActive() {
        return this == QUEUED || this == RUNNING;
    }
}
