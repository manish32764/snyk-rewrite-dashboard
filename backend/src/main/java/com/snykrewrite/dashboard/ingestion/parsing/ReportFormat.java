package com.snykrewrite.dashboard.ingestion.parsing;

public enum ReportFormat {
    /** .xlsx workbook (any sheet layout; columns are recognised by header aliases). */
    EXCEL,
    /** Comma / semicolon / tab separated text with a header row. */
    CSV,
    /** Output of {@code snyk test --json} (single project or {@code --all-projects} array). */
    SNYK_CLI_JSON,
    /** SARIF 2.1 (e.g. {@code snyk code test --sarif}). */
    SARIF
}
