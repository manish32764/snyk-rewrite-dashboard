package com.snykrewrite.dashboard.ingestion.application;

/** Published after an upload has been recorded for at least one repository. Listeners must not fail the upload. */
public record ReportIngestedEvent(long uploadId, int projects, int findings) {
}
