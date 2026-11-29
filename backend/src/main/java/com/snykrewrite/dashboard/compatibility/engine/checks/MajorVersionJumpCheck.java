package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Semantic-versioning signal. Behavioural changes (defaults, removed configuration keys, javax -&gt; jakarta)
 * are invisible to linkage checks, so a major jump is always worth a human read of the release notes.
 */
@Component
@Order(5)
class MajorVersionJumpCheck implements CompatibilityCheck {

    @Override
    public String name() {
        return "semver";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        if (!FixVersionSelector.isMajorJump(ctx.fromVersion(), ctx.toVersion())) {
            return List.of();
        }
        return List.of(new FindingDraft(FindingKind.MAJOR_VERSION_JUMP, FindingSeverity.MINOR,
                ctx.fromVersion() + " -> " + ctx.toVersion(),
                "Major version change. Linkage checks cannot see behavioural or configuration changes; review the "
                        + "release notes / migration guide (an OpenRewrite migration recipe may exist).",
                null, Map.of()));
    }
}
