package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * When the project has been built before (target/classes, build/classes), its own bytecode is checked exactly
 * like a dependency: certain, member-level answers that confirm or refute the lexical source check.
 */
@Component
@Order(30)
class ProjectBytecodeCheck implements CompatibilityCheck {

    private final RemovedApiLinkage linkage;

    ProjectBytecodeCheck(RemovedApiLinkage linkage) {
        this.linkage = linkage;
    }

    @Override
    public String name() {
        return "project-bytecode";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        List<Path> dirs = ctx.compiledClassDirs();
        if (dirs.isEmpty() || ctx.diff().isEmpty()) {
            return List.of();
        }
        List<FindingDraft> findings = new ArrayList<>();
        for (Path dir : dirs) {
            String location = ctx.workspace().map(w -> w.relativize(dir).toString().replace('\\', '/')).orElse(dir.toString());
            for (RemovedApiLinkage.Hit hit : linkage.find(dir, ctx.diff(), ctx.multiRelease())) {
                findings.add(new FindingDraft(
                        hit.classRemoved() ? FindingKind.REMOVED_CLASS_USED_BY_SOURCE : FindingKind.REMOVED_MEMBER_USED_BY_SOURCE,
                        FindingSeverity.BLOCKER, hit.apiSymbol(),
                        "Confirmed in compiled project classes (%s): %d class(es) link against %s, which %s does not provide."
                                .formatted(location, hit.referrers().size(), hit.apiSymbol(), ctx.toVersion()),
                        location + " :: " + hit.referrers().iterator().next(),
                        Map.of("apiSymbol", hit.apiSymbol(), "referrers", RemovedApiLinkage.sample(hit.referrers()),
                                "confirmedByBytecode", true)));
            }
        }
        return findings;
    }
}
