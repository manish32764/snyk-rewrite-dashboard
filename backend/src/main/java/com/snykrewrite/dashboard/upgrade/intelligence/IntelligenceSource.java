package com.snykrewrite.dashboard.upgrade.intelligence;

/** Where a vulnerability count came from, in descending order of authority. */
public enum IntelligenceSource {
    /** Snyk REST API "List issues for a package" (by purl). Same database as the uploaded reports. */
    SNYK,
    /** OSV.dev (GitHub Advisory Database, etc.). Free and keyless; a good proxy when Snyk is not configured. */
    OSV,
    /** Derived from previously uploaded reports that observed this exact version. */
    UPLOADED_REPORTS
}
