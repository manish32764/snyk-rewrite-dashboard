package com.snykrewrite.dashboard.upgrade.domain;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.ExplicitRecommendation;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Domain service: condenses a project's dependency findings into one upgrade per (module, package, version).
 * The report's own plan wins when present; otherwise the target is the highest per-issue fix, i.e. the lowest
 * version that clears every listed issue on that package.
 */
@Component
public class UpgradeRecommendationPlanner {

    public List<RecommendationDraft> plan(Collection<NormalizedFinding> findings,
                                          Collection<ExplicitRecommendation> explicit) {
        Map<Key, List<NormalizedFinding>> grouped = new LinkedHashMap<>();
        findings.stream()
                .filter(f -> f.type() == IssueType.DEPENDENCY && f.installedVersion() != null)
                .forEach(f -> grouped.computeIfAbsent(new Key(f.module(), f.pkg(), f.installedVersion()),
                        k -> new ArrayList<>()).add(f));

        Map<Key, ExplicitRecommendation> plan = new LinkedHashMap<>();
        explicit.forEach(r -> plan.putIfAbsent(new Key(moduleOf(r.module()), r.pkg(), r.currentVersion()), r));

        List<RecommendationDraft> drafts = new ArrayList<>();
        grouped.forEach((key, group) -> {
            ExplicitRecommendation stated = plan.remove(key);
            String target = Optional.ofNullable(stated).map(ExplicitRecommendation::targetVersion)
                    .or(() -> highest(group.stream().map(NormalizedFinding::recommendedVersion).toList()))
                    .orElse(null);
            NormalizedFinding first = group.getFirst();
            drafts.add(new RecommendationDraft(key.module(), key.pkg(), key.version(), target,
                    first.direct(), first.introducedThrough(),
                    SeverityCounts.of(group.stream().map(NormalizedFinding::severity).toList()),
                    FixVersionSelector.isMajorJump(key.version(), target)));
        });
        // Plan rows without detailed findings (e.g. a plan-only spreadsheet) are still useful.
        plan.forEach((key, r) -> drafts.add(new RecommendationDraft(key.module(), key.pkg(), key.version(),
                r.targetVersion(), r.direct(), r.introducedThrough(), SeverityCounts.ZERO,
                FixVersionSelector.isMajorJump(key.version(), r.targetVersion()))));
        return drafts;
    }

    private static Optional<String> highest(List<String> versions) {
        return versions.stream().filter(Objects::nonNull).map(ArtifactVersion::of)
                .max(ArtifactVersion::compareTo).map(ArtifactVersion::raw);
    }

    private static String moduleOf(String module) {
        return module == null || module.isBlank() ? NormalizedFinding.ROOT_MODULE : module.trim();
    }

    private record Key(String module, PackageCoordinate pkg, String version) {
    }
}
