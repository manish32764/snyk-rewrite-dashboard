package com.snykrewrite.dashboard.findings.domain;

public enum IssueType {
    /** Vulnerable third-party package (SCA). */
    DEPENDENCY,
    /** Flaw in first-party source (SAST). */
    CODE
}
