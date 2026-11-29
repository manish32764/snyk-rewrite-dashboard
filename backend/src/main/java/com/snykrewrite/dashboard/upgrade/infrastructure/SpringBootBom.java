package com.snykrewrite.dashboard.upgrade.infrastructure;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformBom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Spring Boot's {@code spring-boot-dependencies} as a {@link PlatformBom}, read from the Maven repository.
 * POMs are cached on disk by the repository client; resolved version maps are memoised here (a release never
 * changes), the release list is refreshed every few hours. Unavailable data yields empty answers, never errors.
 */
@Component
class SpringBootBom implements PlatformBom {

    private static final Logger log = LoggerFactory.getLogger(SpringBootBom.class);
    private static final PackageCoordinate BOM = PackageCoordinate.maven("org.springframework.boot", "spring-boot-dependencies");
    private static final Duration RELEASES_TTL = Duration.ofHours(6);

    private final ArtifactRepository repository;
    private final EffectivePomResolver resolver;
    private final Clock clock;
    private final Map<String, CompletableFuture<Map<String, String>>> managed = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private volatile List<String> releases = List.of();
    private volatile Instant releasesFetchedAt = Instant.EPOCH;

    SpringBootBom(ArtifactRepository repository, EffectivePomResolver resolver, Clock clock) {
        this.repository = repository;
        this.resolver = resolver;
        this.clock = clock;
    }

    @Override
    public List<String> candidatesAfter(String current) {
        ArtifactVersion now = ArtifactVersion.of(current);
        Map<String, ArtifactVersion> latestPerLine = new LinkedHashMap<>();
        releases().stream().map(ArtifactVersion::of)
                .filter(v -> !v.isPreRelease() && v.isNewerThan(now))
                .forEach(v -> latestPerLine.merge(v.major() + "." + v.minor(), v, (a, b) -> a.compareTo(b) >= 0 ? a : b));
        return latestPerLine.values().stream().sorted(Comparator.naturalOrder()).map(ArtifactVersion::raw).toList();
    }

    @Override
    public Map<String, String> managedVersions(String release) {
        CompletableFuture<Map<String, String>> future = managed.computeIfAbsent(release,
                r -> CompletableFuture.supplyAsync(() -> resolve(r), executor));
        Map<String, String> result = future.join();
        if (result.isEmpty()) {
            managed.remove(release, future); // retry later (offline / not published)
        }
        return result;
    }

    /** Resolves the latest release of every Boot line in the background, so the first plan is fast. */
    @EventListener(ApplicationReadyEvent.class)
    void warmUp() {
        Thread.ofVirtual().name("boot-bom-warmup").start(() -> {
            long started = System.nanoTime();
            List<String> lines = candidatesAfter("2.0.0");
            lines.parallelStream().forEach(this::managedVersions);
            log.info("Spring Boot BOMs ready: {} lines in {} ms", lines.size(), (System.nanoTime() - started) / 1_000_000);
        });
    }

    private Map<String, String> resolve(String release) {
        try {
            return Map.copyOf(resolver.managedVersions(BOM, release));
        } catch (RuntimeException e) {
            log.warn("Could not resolve Spring Boot {} BOM: {}", release, e.getMessage());
            return Map.of();
        }
    }

    private List<String> releases() {
        Instant now = clock.instant();
        if (releases.isEmpty() || releasesFetchedAt.plus(RELEASES_TTL).isBefore(now)) {
            synchronized (this) {
                if (releases.isEmpty() || releasesFetchedAt.plus(RELEASES_TTL).isBefore(now)) {
                    List<String> fetched = repository.versions(BOM);
                    if (!fetched.isEmpty()) {
                        releases = fetched;
                        releasesFetchedAt = now;
                    }
                }
            }
        }
        return releases;
    }
}
