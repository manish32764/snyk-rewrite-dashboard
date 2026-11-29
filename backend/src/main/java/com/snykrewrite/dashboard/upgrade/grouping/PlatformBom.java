package com.snykrewrite.dashboard.upgrade.grouping;

import java.util.List;
import java.util.Map;

/**
 * Port: a platform BOM (Spring Boot's {@code spring-boot-dependencies}) - which releases exist, and which version of
 * every jar a release manages. Implemented over a Maven repository; empty answers mean "unknown" (offline).
 */
public interface PlatformBom {

    /** Candidate releases newer than {@code current}: the latest patch of every newer line, oldest first. */
    List<String> candidatesAfter(String current);

    /** {@code group:artifact -> version} managed by that release, including imported BOMs. */
    Map<String, String> managedVersions(String release);

    /** A platform that knows nothing; grouping then falls back to release trains. */
    PlatformBom NONE = new PlatformBom() {
        @Override
        public List<String> candidatesAfter(String current) {
            return List.of();
        }

        @Override
        public Map<String, String> managedVersions(String release) {
            return Map.of();
        }
    };
}
