package com.snykrewrite.dashboard.advisor.application;

import com.snykrewrite.dashboard.compatibility.application.CompatibilityAnalysisService;
import com.snykrewrite.dashboard.compatibility.application.CompatibilityAnalysisService.AnalysisView;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Before Claude reviews a plan, every jar change in scope gets the dashboard's binary compatibility check (javap API
 * diff, jdeps, constant-pool references, resolved classpath, source usages) - so the review rests on evidence about
 * what the code and the other jars actually link against, not only on reading source.
 */
@Component
class CompatibilityEvidence {

    private static final Logger log = LoggerFactory.getLogger(CompatibilityEvidence.class);
    /** Token and time guard-rail: the most valuable changes first. */
    static final int MAX_CHANGES = 30;
    private static final Duration WAIT = Duration.ofMinutes(15);

    /** What was checked: per verdict, how many jar changes. */
    record Summary(int requested, int completed, int failed, Map<String, Long> verdicts) {
    }

    private record Change(PackageCoordinate pkg, String from, String to, int weight) {
    }

    private final CompatibilityAnalysisService analyses;

    CompatibilityEvidence(CompatibilityAnalysisService analyses) {
        this.analyses = analyses;
    }

    Summary gather(long projectId, RepoFixPlan plan, FixPlanReviewPrompt.Scope scope, Consumer<String> progress) {
        Map<String, Change> changes = new LinkedHashMap<>();
        plan.solutions().stream().filter(s -> FixPlanReviewPrompt.inScope(s, scope)).forEach(s -> {
            UpgradeGroup g = s.group();
            g.members().stream()
                    .filter(m -> m.toVersion() != null && !m.fromVersion().equals(m.toVersion()))
                    // a Boot-property patch is only this jar change when it stays on one release line
                    .filter(m -> g.kind() != UpgradeGroup.Kind.BOOT_PROPERTY
                            || ArtifactVersion.of(m.fromVersion()).sameLine(ArtifactVersion.of(m.toVersion())))
                    .forEach(m -> changes.merge(m.packageName() + "|" + m.fromVersion() + "|" + m.toVersion(),
                            new Change(PackageCoordinate.parse(m.packageName(), PackageCoordinate.MAVEN), m.fromVersion(),
                                    m.toVersion(), m.fixes().weightedScore()),
                            (a, b) -> new Change(a.pkg(), a.from(), a.to(), a.weight() + b.weight())));
        });
        List<Change> selected = changes.values().stream()
                .sorted(Comparator.comparingInt(Change::weight).reversed()).limit(MAX_CHANGES).toList();
        List<Long> ids = new ArrayList<>();
        for (Change c : selected) {
            try {
                ids.add(analyses.request(projectId, c.pkg(), c.from(), c.to(), false).id());
            } catch (RuntimeException e) {
                log.debug("Analysis of {} not requested: {}", c.pkg(), e.getMessage());
            }
        }
        Instant deadline = Instant.now().plus(WAIT);
        List<AnalysisView> views = List.of();
        while (Instant.now().isBefore(deadline)) {
            Set<Long> wanted = Set.copyOf(ids);
            views = analyses.forProject(projectId).stream().filter(v -> wanted.contains(v.id())).toList();
            long done = views.stream().filter(v -> !isActive(v)).count();
            progress.accept("Binary compatibility check (javap / jdeps): " + done + " of " + ids.size() + " jar changes done");
            if (done >= ids.size()) {
                break;
            }
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        Map<String, Long> verdicts = views.stream().filter(v -> "COMPLETED".equals(v.status()) && v.verdict() != null)
                .collect(Collectors.groupingBy(AnalysisView::verdict, LinkedHashMap::new, Collectors.counting()));
        return new Summary(ids.size(), (int) views.stream().filter(v -> "COMPLETED".equals(v.status())).count(),
                (int) views.stream().filter(v -> "FAILED".equals(v.status())).count(), verdicts);
    }

    private static boolean isActive(AnalysisView v) {
        return "QUEUED".equals(v.status()) || "RUNNING".equals(v.status());
    }
}
