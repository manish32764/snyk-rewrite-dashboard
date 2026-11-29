package com.snykrewrite.dashboard.findings.domain;

/**
 * Port: persists a snapshot and reconciles the project's issue lifecycle against it. Must run inside the
 * caller's transaction so a project's snapshot, issues and recommendations commit atomically.
 */
public interface SnapshotWriter {

    SnapshotOutcome record(SnapshotCommand command);
}
