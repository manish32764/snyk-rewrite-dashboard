package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.bytecode.ClassContainer;
import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import com.snykrewrite.dashboard.compatibility.workspace.ResolvedClasspath;
import com.snykrewrite.dashboard.compatibility.workspace.SourceIndex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Transitive safety: other jars on the project's runtime classpath that were compiled against the old version and
 * link to API it no longer has. These do not show up at compile time - they fail with NoClassDefFoundError /
 * NoSuchMethodError only when a particular code path runs, which is exactly what this check surfaces up front.
 */
@Component
@Order(40)
class DependencyConsumerCheck implements CompatibilityCheck {

    private static final Logger log = LoggerFactory.getLogger(DependencyConsumerCheck.class);

    private final RemovedApiLinkage linkage;

    DependencyConsumerCheck(RemovedApiLinkage linkage) {
        this.linkage = linkage;
    }

    @Override
    public String name() {
        return "dependency-consumers";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        if (ctx.diff().isEmpty()) {
            return List.of();
        }
        ResolvedClasspath classpath = ctx.classpath();
        List<FindingDraft> findings = new ArrayList<>();
        if (classpath.entries().isEmpty()) {
            findings.add(FindingDraft.limitation(name(), "The project's dependency classpath could not be resolved ("
                    + String.join("; ", classpath.diagnostics()) + "), so other jars were not checked."));
            return findings;
        }
        Set<String> fragments = ctx.diff().affectedClasses().stream()
                .map(c -> c.contains(".") ? c.substring(0, c.lastIndexOf('.') + 1).replace('.', '/') : c)
                .collect(Collectors.toSet());
        int scanned = 0;
        for (ResolvedClasspath.Entry entry : classpath.without(ctx.pkg())) {
            ClassContainer jar = ClassContainer.of(entry.jar());
            if (!jar.mentionsAny(fragments)) {
                continue;
            }
            scanned++;
            try {
                for (RemovedApiLinkage.Hit hit : linkage.find(entry.jar(), ctx.diff(), ctx.multiRelease())) {
                    String consumer = entry.pkg().displayName() + ":" + entry.version();
                    findings.add(new FindingDraft(
                            hit.classRemoved() ? FindingKind.REMOVED_CLASS_USED_BY_DEPENDENCY
                                    : FindingKind.REMOVED_MEMBER_USED_BY_DEPENDENCY,
                            FindingSeverity.BLOCKER, hit.apiSymbol(),
                            ("%s links against %s, which %s %s removes. It fails at runtime (%s) when that code path runs. "
                                    + "Upgrade %s to a release built for %s %s, or keep both in step.")
                                    .formatted(consumer, hit.apiSymbol(), ctx.pkg(), ctx.toVersion(),
                                            hit.classRemoved() ? "NoClassDefFoundError" : "NoSuchMethodError / NoSuchFieldError",
                                            entry.pkg().displayName(), ctx.pkg().name(), ctx.toVersion()),
                            consumer + " :: " + hit.referrers().iterator().next(),
                            Map.of("apiSymbol", hit.apiSymbol(), "consumer", consumer,
                                    "referrers", RemovedApiLinkage.sample(hit.referrers()),
                                    "reachableFrom", reachableFrom(ctx, hit))));
                }
            } catch (RuntimeException e) {
                log.warn("jdeps failed on {}: {}", entry.jar(), e.getMessage());
                findings.add(FindingDraft.limitation(name(), "Could not analyse " + entry.jar().getFileName()
                        + ": " + e.getMessage()));
            }
        }
        log.debug("Consumer scan: {} of {} jars needed jdeps", scanned, classpath.entries().size());
        return findings;
    }

    /**
     * Third level of the call hierarchy: for each dependency class that calls the removed API, the first-party
     * source locations that reference that class. Empty lists mean "reached only through the framework".
     */
    private static Map<String, List<SourceIndex.Usage>> reachableFrom(AnalysisContext ctx, RemovedApiLinkage.Hit hit) {
        Map<String, List<SourceIndex.Usage>> out = new java.util.LinkedHashMap<>();
        ctx.sources().ifPresent(index -> RemovedApiLinkage.sample(hit.referrers()).forEach(referrer -> {
            List<SourceIndex.Usage> usages = index.classUsages(referrer);
            out.put(referrer, usages.subList(0, Math.min(10, usages.size())));
        }));
        return out;
    }
}
