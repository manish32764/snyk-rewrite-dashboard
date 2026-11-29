package com.snykrewrite.dashboard.upgrade.grouping;

import java.util.Map;
import java.util.Optional;

/**
 * Port: the Spring Cloud release train. Every Spring Cloud starter (Eureka, Config, OpenFeign, Gateway...) is
 * released under one train version ({@code 2025.0.3}) built against one Spring Boot line, so a repository moves
 * Spring Cloud as a whole, to the release made for its Spring Boot version - never starter by starter.
 */
public interface SpringCloudReleases {

    /**
     * @param version     the train version ({@code spring-cloud.version})
     * @param bootVersion the Spring Boot version that release is built and tested with
     * @param managed     {@code group:artifact -> version} of every jar the release manages
     */
    record Release(String version, String bootVersion, Map<String, String> managed) {
    }

    /** The newest release built for the same Spring Boot line (major.minor); empty when there is none. */
    Optional<Release> forBoot(String bootVersion);

    /** False when the release data could not be read (offline): the caller then cannot judge compatibility. */
    boolean known();

    SpringCloudReleases NONE = new SpringCloudReleases() {
        @Override
        public Optional<Release> forBoot(String bootVersion) {
            return Optional.empty();
        }

        @Override
        public boolean known() {
            return false;
        }
    };
}
