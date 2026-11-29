package com.snykrewrite.dashboard.upgrade.application;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.intelligence.CompositeVulnerabilityIntelligence;
import com.snykrewrite.dashboard.upgrade.intelligence.IntelligenceSource;
import com.snykrewrite.dashboard.upgrade.intelligence.VersionRisk;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "If I move from A to B, what do I gain and what do I take on?" - per-severity vulnerability counts for both
 * versions from one intelligence source, the advisories fixed and introduced, and a net verdict.
 */
@Service
public class UpgradeImpactService {

    private static final int MAX_CANDIDATES = 12;
    private static final int MAX_PARALLEL_LOOKUPS = 8;

    private final CompositeVulnerabilityIntelligence intelligence;
    private final ArtifactRepository artifacts;

    public UpgradeImpactService(CompositeVulnerabilityIntelligence intelligence, ArtifactRepository artifacts) {
        this.intelligence = intelligence;
        this.artifacts = artifacts;
    }

    public enum Net { NET_GAIN, NET_LOSS, NEUTRAL, UNKNOWN }

    public record UpgradeImpact(String packageName, String purlFrom, String purlTo, String fromVersion, String toVersion,
                                IntelligenceSource source, SeverityCounts current, SeverityCounts target,
                                SeverityCounts delta, List<String> fixed, List<String> introduced, int riskReduction,
                                Net net, boolean majorJump) {
    }

    public record VersionCandidate(String version, boolean sameMajor, SeverityCounts counts, IntelligenceSource source,
                                   int riskReduction, boolean clean) {
    }

    public UpgradeImpact assess(PackageCoordinate pkg, String from, String to) {
        boolean major = FixVersionSelector.isMajorJump(from, to);
        return intelligence.compare(pkg, from, to)
                .map(c -> impact(pkg, c.from(), c.to(), major))
                .orElseGet(() -> new UpgradeImpact(pkg.displayName(), pkg.purl(from), pkg.purl(to), from, to, null,
                        null, null, null, List.of(), List.of(), 0, Net.UNKNOWN, major));
    }

    /** Distinct upgrades are assessed concurrently (I/O bound remote lookups) with bounded parallelism. */
    public List<UpgradeImpact> assessAll(List<UpgradeImpactRequest> requests) {
        Map<String, UpgradeImpactRequest> unique = new LinkedHashMap<>();
        requests.forEach(r -> unique.putIfAbsent(r.packageName() + "|" + r.fromVersion() + "|" + r.toVersion(), r));
        java.util.concurrent.Semaphore permits = new java.util.concurrent.Semaphore(MAX_PARALLEL_LOOKUPS);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            List<java.util.concurrent.Future<UpgradeImpact>> futures = unique.values().stream()
                    .map(r -> executor.submit(() -> {
                        permits.acquire();
                        try {
                            return assess(PackageCoordinate.parse(r.packageName(), "maven"), r.fromVersion(), r.toVersion());
                        } finally {
                            permits.release();
                        }
                    }))
                    .toList();
            return futures.stream().map(f -> {
                try {
                    return f.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted", e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }).toList();
        }
    }

    public record UpgradeImpactRequest(String packageName, String fromVersion, String toVersion) {
    }

    /**
     * Release versions newer than {@code current}: every recent one on the current major line plus the newest of
     * each later major line, each scored with the same source as the current version.
     */
    public List<VersionCandidate> candidates(PackageCoordinate pkg, String current) {
        ArtifactVersion now = ArtifactVersion.of(current);
        List<ArtifactVersion> newer = artifacts.versions(pkg).stream()
                .map(ArtifactVersion::of)
                .filter(v -> v.isNewerThan(now) && !v.isPreRelease())
                .toList();
        List<ArtifactVersion> picked = new ArrayList<>();
        Set<Long> majorsSeen = new HashSet<>();
        for (int i = newer.size() - 1; i >= 0 && picked.size() < MAX_CANDIDATES; i--) {
            ArtifactVersion v = newer.get(i);
            boolean sameMajor = v.major() == now.major();
            if (sameMajor ? picked.stream().filter(p -> p.major() == now.major()).count() < 8 : majorsSeen.add(v.major())) {
                picked.add(v);
            }
        }
        picked.sort(ArtifactVersion::compareTo);
        List<VersionCandidate> out = new ArrayList<>();
        for (ArtifactVersion v : picked) {
            intelligence.compare(pkg, current, v.raw()).ifPresent(c -> out.add(new VersionCandidate(v.raw(),
                    v.major() == now.major(), c.to().counts(), c.to().source(),
                    c.from().counts().weightedScore() - c.to().counts().weightedScore(), c.to().counts().total() == 0)));
        }
        return out;
    }

    private static UpgradeImpact impact(PackageCoordinate pkg, VersionRisk from, VersionRisk to, boolean major) {
        Set<String> before = new HashSet<>(from.advisoryIds());
        Set<String> after = new HashSet<>(to.advisoryIds());
        List<String> fixed = from.advisoryIds().stream().filter(id -> !after.contains(id)).sorted().toList();
        List<String> introduced = to.advisoryIds().stream().filter(id -> !before.contains(id)).sorted().toList();
        int reduction = from.counts().weightedScore() - to.counts().weightedScore();
        Net net = reduction > 0 ? Net.NET_GAIN : reduction < 0 ? Net.NET_LOSS : Net.NEUTRAL;
        return new UpgradeImpact(pkg.displayName(), pkg.purl(from.version()), pkg.purl(to.version()), from.version(),
                to.version(), from.source(), from.counts(), to.counts(), to.counts().minus(from.counts()), fixed,
                introduced, reduction, net, major);
    }
}
