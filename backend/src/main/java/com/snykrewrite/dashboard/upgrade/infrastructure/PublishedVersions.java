package com.snykrewrite.dashboard.upgrade.infrastructure;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.grouping.ArtifactVersions;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link ArtifactVersions} over the Maven repository's {@code maven-metadata.xml}, cached per artifact. An artifact the
 * repository knows nothing about (offline, private) is assumed published, so availability never blocks a plan by itself.
 */
@Component
class PublishedVersions implements ArtifactVersions {

    private static final Duration TTL = Duration.ofHours(12);

    private record Entry(Set<String> versions, Instant fetchedAt) {
    }

    private final ArtifactRepository repository;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    PublishedVersions(ArtifactRepository repository) {
        this.repository = repository;
    }

    private Set<String> versions(String coordinate) {
        Entry e = cache.get(coordinate);
        if (e == null || e.fetchedAt().plus(TTL).isBefore(Instant.now())) {
            Set<String> fetched;
            try {
                fetched = Set.copyOf(repository.versions(PackageCoordinate.parse(coordinate, PackageCoordinate.MAVEN)));
            } catch (RuntimeException unavailable) {
                fetched = Set.of();
            }
            e = new Entry(fetched, Instant.now());
            cache.put(coordinate, e);
        }
        return e.versions();
    }

    @Override
    public boolean published(String coordinate, String version) {
        Set<String> all = versions(coordinate);
        return all.isEmpty() || all.contains(version);
    }

    @Override
    public Optional<String> resolve(String coordinate, String version) {
        Set<String> all = versions(coordinate);
        if (all.isEmpty() || all.contains(version)) {
            return Optional.of(version);
        }
        // Same number, published with a qualifier: 4.1.118 -> 4.1.118.Final, 33.7.2 -> 33.7.2-jre, 9.4.57 -> 9.4.57.v2024...
        return all.stream()
                .filter(v -> v.length() > version.length() && v.startsWith(version)
                        && (v.charAt(version.length()) == '.' || v.charAt(version.length()) == '-')
                        && !Character.isDigit(v.charAt(version.length() + 1 < v.length() ? version.length() + 1 : version.length())))
                .filter(v -> !v.toLowerCase().contains("android") && !v.matches(".*(?i)(alpha|beta|rc|cr|m\\d|snapshot).*"))
                .min(Comparator.comparingInt((String v) -> rank(v.substring(version.length()))).thenComparing(String::length));
    }

    private static int rank(String qualifier) {
        String q = qualifier.toLowerCase();
        return q.equals(".final") || q.equals("-jre") || q.equals(".release") ? 0 : 1;
    }
}
