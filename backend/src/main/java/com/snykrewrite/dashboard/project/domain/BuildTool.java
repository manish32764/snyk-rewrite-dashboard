package com.snykrewrite.dashboard.project.domain;

import java.util.Locale;

public enum BuildTool {
    MAVEN, GRADLE, UNKNOWN;

    public static BuildTool parse(String raw) {
        if (raw == null) {
            return UNKNOWN;
        }
        String v = raw.toLowerCase(Locale.ROOT);
        if (v.contains("maven") || v.endsWith("pom.xml")) {
            return MAVEN;
        }
        if (v.contains("gradle")) {
            return GRADLE;
        }
        return UNKNOWN;
    }
}
