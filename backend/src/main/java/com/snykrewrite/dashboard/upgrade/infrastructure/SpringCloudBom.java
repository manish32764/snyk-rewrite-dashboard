package com.snykrewrite.dashboard.upgrade.infrastructure;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.compatibility.artifact.PomModel;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.grouping.SpringCloudReleases;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * {@link SpringCloudReleases} read from Maven Central. A release's Spring Boot version is the
 * {@code spring-boot.version} property of {@code spring-cloud-build} at the version of the release's
 * {@code spring-cloud-dependencies-parent} (e.g. 2025.0.3 -> 4.3.4 -> Boot 3.5.15); the jars it manages come from
 * the {@code spring-cloud-dependencies} BOM with its imports. Releases never change, so answers are memoised.
 */
@Component
class SpringCloudBom implements SpringCloudReleases {

    private static final Logger log = LoggerFactory.getLogger(SpringCloudBom.class);
    private static final PackageCoordinate BOM = PackageCoordinate.maven("org.springframework.cloud", "spring-cloud-dependencies");
    private static final PackageCoordinate BUILD = PackageCoordinate.maven("org.springframework.cloud", "spring-cloud-build");
    private static final Pattern PRE_RELEASE = Pattern.compile("(?i).*(M\\d+|RC\\d*|SNAPSHOT|BUILD).*");
    private static final Duration TTL = Duration.ofHours(6);

    private record Entry(String version, String bootVersion) {
    }

    private final ArtifactRepository repository;
    private final EffectivePomResolver resolver;
    private final Map<String, Optional<String>> bootOf = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> managed = new ConcurrentHashMap<>();
    private volatile List<Entry> releases = List.of();
    private volatile Instant fetchedAt = Instant.EPOCH;

    SpringCloudBom(ArtifactRepository repository, EffectivePomResolver resolver) {
        this.repository = repository;
        this.resolver = resolver;
    }

    @Override
    public Optional<Release> forBoot(String bootVersion) {
        String line = line(bootVersion);
        List<Entry> all = releases();
        // Newest release built for the same Boot line (the list is oldest first).
        for (int i = all.size() - 1; i >= 0; i--) {
            Entry e = all.get(i);
            if (line.equals(line(e.bootVersion()))) {
                Map<String, String> m = managed.computeIfAbsent(e.version(), v -> {
                    try {
                        return Map.copyOf(resolver.managedVersions(BOM, v));
                    } catch (RuntimeException ex) {
                        log.warn("Could not read Spring Cloud {} BOM: {}", v, ex.getMessage());
                        return Map.of();
                    }
                });
                return m.isEmpty() ? Optional.empty() : Optional.of(new Release(e.version(), e.bootVersion(), m));
            }
        }
        return Optional.empty();
    }

    @Override
    public boolean known() {
        return !releases().isEmpty();
    }

    @EventListener(ApplicationReadyEvent.class)
    void warmUp() {
        Thread.ofVirtual().name("spring-cloud-bom-warmup").start(() -> {
            long t = System.nanoTime();
            int n = releases().size();
            log.info("Spring Cloud releases ready: {} in {} ms", n, (System.nanoTime() - t) / 1_000_000);
        });
    }

    private synchronized List<Entry> releases() {
        if (!releases.isEmpty() && fetchedAt.plus(TTL).isAfter(Instant.now())) {
            return releases;
        }
        List<Entry> out = new ArrayList<>();
        try {
            for (String v : repository.versions(BOM)) {
                if (PRE_RELEASE.matcher(v).matches() && !v.matches("(?i).*\\.SR\\d+$")) {
                    continue;
                }
                bootOf.computeIfAbsent(v, this::readBoot).ifPresent(b -> out.add(new Entry(v, b)));
            }
        } catch (RuntimeException e) {
            log.warn("Could not list Spring Cloud releases: {}", e.getMessage());
        }
        if (!out.isEmpty()) {
            releases = List.copyOf(out);
            fetchedAt = Instant.now();
        }
        return releases;
    }

    /** spring-cloud-dependencies:V -> parent spring-cloud-dependencies-parent:P -> spring-cloud-build:P spring-boot.version */
    private Optional<String> readBoot(String release) {
        try {
            Optional<PomModel> bom = repository.pom(BOM, release).map(PomModel::read);
            if (bom.isEmpty() || bom.get().parent() == null) {
                return Optional.empty();
            }
            String buildVersion = bom.get().parent().version();
            Optional<PomModel> build = repository.pom(BUILD, buildVersion).map(PomModel::read);
            return build.map(b -> b.properties().get("spring-boot.version")).filter(b -> b != null && !b.isBlank() && !b.contains("$"));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static String line(String version) {
        String[] p = version.split("[.-]");
        return p.length >= 2 ? p[0] + "." + p[1] : version;
    }
}
