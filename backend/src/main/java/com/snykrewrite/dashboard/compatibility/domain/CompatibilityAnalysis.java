package com.snykrewrite.dashboard.compatibility.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.ColumnTransformer;

import java.time.Instant;

/**
 * Aggregate root of one "can project P move package X from A to B?" run.
 * State machine: QUEUED -&gt; RUNNING -&gt; COMPLETED (with verdict) | FAILED. Findings are owned by the aggregate and
 * written together with completion.
 */
@Entity
@Table(name = "compatibility_analysis")
public class CompatibilityAnalysis {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "project_id", nullable = false, updatable = false)
    private long projectId;

    @Column(name = "package_id", nullable = false, updatable = false)
    private long packageId;

    @Column(name = "from_version", nullable = false, updatable = false)
    private String fromVersion;

    @Column(name = "to_version", nullable = false, updatable = false)
    private String toVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private AnalysisStatus status;

    @Enumerated(EnumType.STRING)
    private Verdict verdict;

    @Column(name = "project_java_release")
    private Short projectJavaRelease;

    @Column(name = "required_java_release")
    private Short requiredJavaRelease;

    @ColumnTransformer(write = "?::jsonb")
    @Column(name = "summary", nullable = false, columnDefinition = "jsonb")
    private String summaryJson = "{}";

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private int rowVersion;

    protected CompatibilityAnalysis() {
        // JPA
    }

    public static CompatibilityAnalysis request(long projectId, long packageId, String from, String to, Instant now) {
        if (from.equals(to)) {
            throw new IllegalArgumentException("From and to versions are identical");
        }
        CompatibilityAnalysis a = new CompatibilityAnalysis();
        a.projectId = projectId;
        a.packageId = packageId;
        a.fromVersion = from;
        a.toVersion = to;
        a.status = AnalysisStatus.QUEUED;
        a.requestedAt = now;
        return a;
    }

    public void start(Instant now) {
        if (status != AnalysisStatus.QUEUED) {
            throw new IllegalStateException("Analysis " + id + " is " + status);
        }
        status = AnalysisStatus.RUNNING;
        startedAt = now;
    }

    public void complete(Verdict verdict, Integer projectRelease, Integer requiredRelease, String summaryJson, Instant now) {
        if (status != AnalysisStatus.RUNNING) {
            throw new IllegalStateException("Analysis " + id + " is " + status);
        }
        this.status = AnalysisStatus.COMPLETED;
        this.verdict = verdict;
        this.projectJavaRelease = projectRelease == null ? null : projectRelease.shortValue();
        this.requiredJavaRelease = requiredRelease == null ? null : requiredRelease.shortValue();
        this.summaryJson = summaryJson;
        this.completedAt = now;
    }

    public void fail(String reason, Instant now) {
        status = AnalysisStatus.FAILED;
        errorMessage = reason == null ? "Unknown error" : reason.substring(0, Math.min(reason.length(), 4000));
        completedAt = now;
    }

    public Long getId() { return id; }
    public long getProjectId() { return projectId; }
    public long getPackageId() { return packageId; }
    public String getFromVersion() { return fromVersion; }
    public String getToVersion() { return toVersion; }
    public AnalysisStatus getStatus() { return status; }
    public Verdict getVerdict() { return verdict; }
    public Integer getProjectJavaRelease() { return projectJavaRelease == null ? null : projectJavaRelease.intValue(); }
    public Integer getRequiredJavaRelease() { return requiredJavaRelease == null ? null : requiredJavaRelease.intValue(); }
    public String getSummaryJson() { return summaryJson; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getRequestedAt() { return requestedAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
