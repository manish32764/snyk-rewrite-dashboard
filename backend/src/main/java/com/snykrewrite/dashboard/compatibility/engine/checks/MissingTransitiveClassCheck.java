package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.bytecode.JdepsAnalyzer;
import com.snykrewrite.dashboard.compatibility.bytecode.JdepsAnalyzer.ClassEdge;
import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import com.snykrewrite.dashboard.compatibility.workspace.ResolvedClasspath;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * "Will the new jar find everything it needs?" Runs {@code jdeps -cp <project classpath>} on both the old and the
 * new jar and reports only classes that are newly unresolved. Diffing against the old jar removes the noise of
 * optional dependencies that were never present (and never needed) in the first place.
 */
@Component
@Order(50)
class MissingTransitiveClassCheck implements CompatibilityCheck {

    private final JdepsAnalyzer jdeps;

    MissingTransitiveClassCheck(JdepsAnalyzer jdeps) {
        this.jdeps = jdeps;
    }

    @Override
    public String name() {
        return "missing-transitive-classes";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        ResolvedClasspath classpath = ctx.classpath();
        if (classpath.entries().isEmpty()) {
            return List.of(FindingDraft.limitation(name(),
                    "Skipped: the project's dependency classpath is unknown, so missing classes cannot be judged."));
        }
        List<Path> others = classpath.without(ctx.pkg()).stream().map(ResolvedClasspath.Entry::jar).toList();
        Set<String> missingBefore = jdeps.missingReferences(ctx.oldJar().path(), others, ctx.multiRelease()).stream()
                .map(ClassEdge::toClass).collect(Collectors.toSet());
        List<ClassEdge> missingAfter = jdeps.missingReferences(ctx.newJar().path(), others, ctx.multiRelease());

        Map<String, Set<String>> byPackage = new TreeMap<>();
        Map<String, Set<String>> users = new TreeMap<>();
        for (ClassEdge edge : missingAfter) {
            if (missingBefore.contains(edge.toClass())) {
                continue;
            }
            String pkg = edge.toClass().contains(".") ? edge.toClass().substring(0, edge.toClass().lastIndexOf('.')) : "";
            byPackage.computeIfAbsent(pkg, k -> new TreeSet<>()).add(edge.toClass());
            users.computeIfAbsent(pkg, k -> new TreeSet<>()).add(edge.fromClass());
        }
        List<FindingDraft> findings = new ArrayList<>();
        byPackage.forEach((pkg, classes) -> findings.add(new FindingDraft(FindingKind.MISSING_TRANSITIVE_CLASS,
                FindingSeverity.MAJOR, pkg + ".*",
                ("%s %s references %d class(es) in package %s that nothing on the project's classpath provides (the old "
                        + "version did not need them). If this is a new required dependency, add it; if it is optional, "
                        + "the code paths in %s will throw NoClassDefFoundError when used.")
                        .formatted(ctx.pkg(), ctx.toVersion(), classes.size(), pkg,
                                String.join(", ", users.get(pkg).stream().limit(3).toList())),
                null,
                Map.of("missingClasses", classes.stream().limit(30).toList(),
                        "usedBy", users.get(pkg).stream().limit(30).toList(),
                        "classpathComplete", classpath.complete()))));
        if (!classpath.complete() && !findings.isEmpty()) {
            findings.add(FindingDraft.limitation(name(), "Classpath was approximated (" + classpath.method()
                    + "); some reported missing classes may in fact be provided by the real build."));
        }
        return findings;
    }
}
