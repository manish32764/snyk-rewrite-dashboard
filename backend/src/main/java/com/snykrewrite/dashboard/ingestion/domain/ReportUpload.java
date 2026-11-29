package com.snykrewrite.dashboard.ingestion.domain;

import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;

/**
 * Aggregate root for an uploaded report. Enforces its state machine:
 * RECEIVED -&gt; PARSING -&gt; COMPLETED | FAILED.
 */
@Entity
@Table(name = "report_upload")
public class ReportUpload {

    private static final int MAX_ERROR_LENGTH = 4_000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "original_filename", nullable = false, updatable = false)
    private String originalFilename;

    @Column(name = "content_type", updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "sha256", nullable = false, updatable = false, columnDefinition = "bpchar(64)")
    private String sha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "detected_format")
    private ReportFormat detectedFormat;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private UploadStatus status;

    @Column(name = "project_hint", updatable = false)
    private String projectHint;

    @Column(name = "findings_parsed", nullable = false)
    private int findingsParsed;

    @Column(name = "projects_affected", nullable = false)
    private int projectsAffected;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "warnings", nullable = false, columnDefinition = "text[]")
    private String[] warnings = new String[0];

    @Column(name = "error_message")
    private String errorMessage;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    @Column(name = "row_version", nullable = false)
    private int rowVersion;

    protected ReportUpload() {
        // JPA
    }

    public static ReportUpload receive(String fileName, String contentType, long size, String sha256,
                                       String projectHint, Instant now) {
        ReportUpload u = new ReportUpload();
        u.originalFilename = fileName;
        u.contentType = contentType;
        u.sizeBytes = size;
        u.sha256 = sha256;
        u.projectHint = projectHint == null || projectHint.isBlank() ? null : projectHint.trim();
        u.status = UploadStatus.RECEIVED;
        u.uploadedAt = now;
        return u;
    }

    public void startParsing() {
        requireStatus(UploadStatus.RECEIVED);
        status = UploadStatus.PARSING;
    }

    public void recognisedAs(ReportFormat format) {
        requireStatus(UploadStatus.PARSING);
        detectedFormat = format;
    }

    public void complete(int findings, int projects, List<String> warningMessages, Instant now) {
        requireStatus(UploadStatus.PARSING);
        status = UploadStatus.COMPLETED;
        findingsParsed = findings;
        projectsAffected = projects;
        warnings = warningMessages.toArray(String[]::new);
        completedAt = now;
    }

    public void fail(String reason, Instant now) {
        status = UploadStatus.FAILED;
        errorMessage = reason == null ? "Unknown error"
                : reason.length() > MAX_ERROR_LENGTH ? reason.substring(0, MAX_ERROR_LENGTH) : reason;
        completedAt = now;
    }

    /** A failed upload of the same bytes may be retried (e.g. after a parser fix); its content is reused. */
    public void retry() {
        requireStatus(UploadStatus.FAILED);
        status = UploadStatus.RECEIVED;
        errorMessage = null;
        completedAt = null;
        detectedFormat = null;
    }

    private void requireStatus(UploadStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Upload %d is %s, expected %s".formatted(id, status, expected));
        }
    }

    public Long getId() { return id; }
    public String getOriginalFilename() { return originalFilename; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }
    public ReportFormat getDetectedFormat() { return detectedFormat; }
    public UploadStatus getStatus() { return status; }
    public String getProjectHint() { return projectHint; }
    public int getFindingsParsed() { return findingsParsed; }
    public int getProjectsAffected() { return projectsAffected; }
    public List<String> getWarnings() { return List.of(warnings); }
    public String getErrorMessage() { return errorMessage; }
    public Instant getUploadedAt() { return uploadedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
