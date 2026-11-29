package com.snykrewrite.dashboard.upgrade.grouping;

import java.util.Optional;

/**
 * Port: "is this version actually published?" Scanners sometimes list fixed versions that exist only in commercial
 * repositories (e.g. extended-support Jetty 9.4 patches) or under another spelling (Snyk says {@code 4.1.118}, Maven
 * Central has {@code 4.1.118.Final}); recommending one breaks the build that imports it.
 * Implementations answer {@code true} when they cannot tell (offline), so availability never blocks a plan by itself.
 */
public interface ArtifactVersions {

    /** @param coordinate {@code group:artifact} */
    boolean published(String coordinate, String version);

    /**
     * The version as it is published: the exact text, else the published version that is the same number with a
     * qualifier ({@code .Final}, {@code -jre}, {@code .v20240111}); empty when the artifact has no such release.
     */
    default Optional<String> resolve(String coordinate, String version) {
        return published(coordinate, version) ? Optional.of(version) : Optional.empty();
    }

    ArtifactVersions ANY = (coordinate, version) -> true;
}
