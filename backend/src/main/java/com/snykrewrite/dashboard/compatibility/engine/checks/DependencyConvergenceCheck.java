package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver.DeclaredDependency;
import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import com.snykrewrite.dashboard.compatibility.workspace.ResolvedClasspath;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The new version's POM declares the versions it was built and tested against. If the project's resolved
 * classpath keeps an older version of one of those (Maven "nearest wins", or a pinned property), the new jar runs
 * against an API it never saw - the classic source of NoSuchMethodError after a "safe" bump.
 */
@Component
@Order(60)
class DependencyConvergenceCheck implements CompatibilityCheck {

    @Override
    public String name() {
        return "dependency-convergence";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        List<DeclaredDependency> declared = ctx.newDeclaredDependencies();
        Map<PackageCoordinate, String> before = ctx.oldDeclaredDependencies().stream()
                .filter(d -> d.version() != null)
                .collect(Collectors.toMap(DeclaredDependency::pkg, DeclaredDependency::version, (a, b) -> a));
        ResolvedClasspath classpath = ctx.classpath();
        List<FindingDraft> findings = new ArrayList<>();
        for (DeclaredDependency dep : declared) {
            if (dep.version() == null || dep.version().contains("[") || dep.version().contains("(")) {
                continue; // ranges and unmanaged versions cannot be compared meaningfully
            }
            Optional<String> resolved = classpath.versionOf(dep.pkg());
            String previouslyRequired = before.get(dep.pkg());
            if (resolved.isEmpty()) {
                if (previouslyRequired == null && !classpath.entries().isEmpty()) {
                    findings.add(new FindingDraft(FindingKind.DEPENDENCY_VERSION_CONFLICT, FindingSeverity.INFO,
                            dep.pkg().displayName() + ":" + dep.version(),
                            "%s %s adds a new runtime dependency %s:%s that the project does not have yet; the build will pull it in."
                                    .formatted(ctx.pkg(), ctx.toVersion(), dep.pkg(), dep.version()),
                            null, Map.of("required", dep.version(), "scope", dep.scope())));
                }
                continue;
            }
            if (ArtifactVersion.of(dep.version()).isNewerThan(ArtifactVersion.of(resolved.get()))) {
                boolean major = ArtifactVersion.of(dep.version()).major() != ArtifactVersion.of(resolved.get()).major();
                findings.add(new FindingDraft(FindingKind.DEPENDENCY_VERSION_CONFLICT,
                        major ? FindingSeverity.MAJOR : FindingSeverity.MINOR,
                        dep.pkg().displayName() + " " + resolved.get() + " < " + dep.version(),
                        ("%s %s was built against %s %s, but the project resolves %s. Unless %s is also raised (manage it "
                                + "in dependencyManagement / a BOM property), calls into it may fail with NoSuchMethodError.")
                                .formatted(ctx.pkg(), ctx.toVersion(), dep.pkg(), dep.version(), resolved.get(), dep.pkg()),
                        null, Map.of("required", dep.version(), "resolved", resolved.get(),
                                "previouslyRequired", previouslyRequired == null ? "none" : previouslyRequired)));
            }
        }
        return findings;
    }
}
