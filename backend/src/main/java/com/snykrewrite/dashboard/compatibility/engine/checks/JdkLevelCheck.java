package com.snykrewrite.dashboard.compatibility.engine.checks;

import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.engine.AnalysisContext;
import com.snykrewrite.dashboard.compatibility.engine.CompatibilityCheck;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Class-file major version of the new jar vs the Java release the project targets. A jar compiled for 17 on a
 * Java 8 project fails to compile ("class file has wrong version") and fails at runtime
 * ({@code UnsupportedClassVersionError}).
 */
@Component
@Order(10)
class JdkLevelCheck implements CompatibilityCheck {

    @Override
    public String name() {
        return "jdk-level";
    }

    @Override
    public List<FindingDraft> evaluate(AnalysisContext ctx) {
        OptionalInt required = ctx.newJar().requiredJavaRelease();
        OptionalInt before = ctx.oldJar().requiredJavaRelease();
        OptionalInt project = ctx.projectJavaRelease();
        if (required.isEmpty()) {
            return List.of();
        }
        Map<String, Object> evidence = Map.of("requiredRelease", required.getAsInt(),
                "previousRequiredRelease", before.isPresent() ? before.getAsInt() : "unknown",
                "projectRelease", project.isPresent() ? project.getAsInt() : "unknown",
                "multiRelease", ctx.newJar().isMultiRelease());
        if (project.isEmpty()) {
            return List.of(new FindingDraft(FindingKind.ANALYSIS_LIMITATION, FindingSeverity.MINOR,
                    "Java " + required.getAsInt(),
                    "The new version needs Java %d+ but the project's Java release could not be read from its build files; set it on the project to check."
                            .formatted(required.getAsInt()), null, evidence));
        }
        if (required.getAsInt() > project.getAsInt()) {
            return List.of(new FindingDraft(FindingKind.JDK_LEVEL_TOO_HIGH, FindingSeverity.BLOCKER,
                    "Java " + required.getAsInt() + " > " + project.getAsInt(),
                    ("%s %s is compiled for Java %d (class file major %d) but the project targets Java %d. Compilation fails "
                            + "with 'class file has wrong version' and runtime fails with UnsupportedClassVersionError. "
                            + "Pick the newest fixed version still built for Java %d, or raise the project's JDK first.")
                            .formatted(ctx.pkg(), ctx.toVersion(), required.getAsInt(), required.getAsInt() + 44,
                                    project.getAsInt(), project.getAsInt()),
                    null, evidence));
        }
        if (before.isPresent() && required.getAsInt() > before.getAsInt()) {
            return List.of(new FindingDraft(FindingKind.JDK_LEVEL_TOO_HIGH, FindingSeverity.INFO,
                    "Java " + before.getAsInt() + " -> " + required.getAsInt(),
                    "The new version raises the minimum Java from %d to %d; the project (Java %d) still satisfies it."
                            .formatted(before.getAsInt(), required.getAsInt(), project.getAsInt()), null, evidence));
        }
        return List.of();
    }
}
