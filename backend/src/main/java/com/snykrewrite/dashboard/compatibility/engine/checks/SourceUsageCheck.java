package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff.RemovedMember;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface.MemberKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import com.snykrewrite.dashboard.compatibility.workspace.SourceIndex;
import com.snykrewrite.dashboard.compatibility.workspace.SourceIndex.Usage;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Source introspection: which first-party files (every module of the repository) import or mention removed
 * classes, and which appear to call removed members. Class-level hits are certain compile errors (BLOCKER);
 * member-level hits are lexical, so MAJOR unless bytecode confirms them (see {@link ProjectBytecodeCheck}).
 */
@Component
@Order(20)
class SourceUsageCheck implements CompatibilityCheck {

    static final int MAX_LOCATIONS = 25;

    @Override
    public String name() {
        return "source-usage";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        Optional<SourceIndex> index = ctx.sources();
        if (index.isEmpty()) {
            return List.of(FindingDraft.limitation(name(),
                    "Project sources were not found on disk, so first-party usage could not be checked."));
        }
        ApiDiff diff = ctx.diff();
        List<FindingDraft> findings = new ArrayList<>();
        for (String removed : diff.removedClasses()) {
            List<Usage> usages = index.get().classUsages(removed);
            if (!usages.isEmpty()) {
                findings.add(new FindingDraft(FindingKind.REMOVED_CLASS_USED_BY_SOURCE, FindingSeverity.BLOCKER, removed,
                        "%s no longer exists in %s %s but %d first-party file(s) use it: compilation fails."
                                .formatted(removed, ctx.pkg(), ctx.toVersion(), usages.size()),
                        usages.getFirst().file() + ":" + usages.getFirst().line(),
                        Map.of("apiSymbol", removed, "usages", limit(usages))));
            }
        }
        for (RemovedMember removed : diff.removedMembers()) {
            List<Usage> usages = index.get().memberUsages(removed.owner(), removed.member().name(),
                    removed.member().kind() == MemberKind.CONSTRUCTOR, removed.member().kind() == MemberKind.FIELD);
            if (usages.isEmpty()) {
                continue;
            }
            String what = removed.signatureChanged()
                    ? "changed signature (old: %s)".formatted(removed.member().declaration())
                    : "was removed (%s)".formatted(removed.member().declaration());
            FindingSeverity severity = removed.maybeInherited() ? FindingSeverity.MINOR : FindingSeverity.MAJOR;
            findings.add(new FindingDraft(FindingKind.REMOVED_MEMBER_USED_BY_SOURCE, severity, removed.symbol(),
                    "%s.%s %s; %d file(s) appear to use it.%s".formatted(removed.owner(), removed.member().name(), what,
                            usages.size(), removed.maybeInherited()
                                    ? " It may still be inherited from a supertype outside this jar." : ""),
                    usages.getFirst().file() + ":" + usages.getFirst().line(),
                    Map.of("apiSymbol", removed.symbol(), "usages", limit(usages), "lexicalMatch", true)));
        }
        return findings;
    }

    private static List<Usage> limit(List<Usage> usages) {
        return usages.subList(0, Math.min(MAX_LOCATIONS, usages.size()));
    }
}
