package com.snykrewrite.dashboard.compatibility.engine;

import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff;
import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import com.snykrewrite.dashboard.compatibility.domain.FindingKind;
import com.snykrewrite.dashboard.compatibility.domain.FindingSeverity;
import com.snykrewrite.dashboard.compatibility.domain.Verdict;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Runs every {@link CompatibilityCheck} against one context (pipeline), isolates check failures, appends the
 * "removed but unused" summary, and derives verdict and confidence.
 */
@Component
public class CompatibilityEngine {

    private static final Logger log = LoggerFactory.getLogger(CompatibilityEngine.class);

    private final List<CompatibilityCheck> checks;

    public CompatibilityEngine(List<CompatibilityCheck> checks) {
        this.checks = List.copyOf(checks);
    }

    public enum Confidence { HIGH, MEDIUM, LOW }

    public record Result(Verdict verdict, Confidence confidence, List<FindingDraft> findings, Map<String, Object> summary,
                         Integer projectJavaRelease, Integer requiredJavaRelease) {
    }

    public Result run(AnalysisContext ctx) {
        // Fail fast on what every check needs: both jars must exist.
        ctx.oldJar();
        ctx.newJar();

        List<FindingDraft> findings = new ArrayList<>();
        Map<String, String> checkOutcomes = new LinkedHashMap<>();
        for (CompatibilityCheck check : checks) {
            long started = System.nanoTime();
            try {
                List<FindingDraft> produced = check.evaluate(ctx);
                findings.addAll(produced);
                checkOutcomes.put(check.name(), "ok (%d findings, %d ms)".formatted(produced.size(),
                        (System.nanoTime() - started) / 1_000_000));
            } catch (RuntimeException e) {
                log.warn("Check {} failed for {} {}->{}", check.name(), ctx.pkg(), ctx.fromVersion(), ctx.toVersion(), e);
                findings.add(FindingDraft.limitation(check.name(), "This step failed: " + e.getMessage()));
                checkOutcomes.put(check.name(), "failed: " + e.getMessage());
            }
        }
        safely(() -> unusedRemovals(ctx.diff(), findings)).flatMap(o -> o).ifPresent(findings::add);

        Verdict verdict = Verdict.from(findings);
        Confidence confidence = confidence(ctx, findings);
        OptionalInt project = safelyInt(ctx::projectJavaRelease);
        OptionalInt required = safelyInt(() -> ctx.newJar().requiredJavaRelease());
        return new Result(verdict, confidence, findings, summary(ctx, findings, checkOutcomes, confidence),
                project.isPresent() ? project.getAsInt() : null, required.isPresent() ? required.getAsInt() : null);
    }

    private static java.util.Optional<FindingDraft> unusedRemovals(ApiDiff diff, List<FindingDraft> findings) {
        Set<Object> used = findings.stream().map(f -> f.evidence().get("apiSymbol"))
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        List<String> unusedClasses = diff.removedClasses().stream().filter(c -> !used.contains(c)).toList();
        List<String> unusedMembers = diff.removedMembers().stream().map(ApiDiff.RemovedMember::symbol)
                .filter(s -> !used.contains(s)).toList();
        if (unusedClasses.isEmpty() && unusedMembers.isEmpty()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new FindingDraft(FindingKind.API_REMOVED_UNUSED, FindingSeverity.INFO,
                "%d classes, %d members".formatted(unusedClasses.size(), unusedMembers.size()),
                "API removed in the new version that neither the project nor its other dependencies appear to use.",
                null, Map.of("classes", unusedClasses.stream().limit(100).toList(),
                        "members", unusedMembers.stream().limit(200).toList())));
    }

    private static Confidence confidence(AnalysisContext ctx, List<FindingDraft> findings) {
        if (ctx.workspace().isEmpty()) {
            return Confidence.LOW;
        }
        boolean classpathComplete = safely(() -> ctx.classpath().complete()).orElse(false);
        boolean failedStep = findings.stream().anyMatch(f -> f.kind() == FindingKind.ANALYSIS_LIMITATION
                && f.detail().startsWith("This step failed"));
        boolean bytecode = safely(() -> !ctx.compiledClassDirs().isEmpty()).orElse(false);
        if (classpathComplete && !failedStep) {
            return bytecode ? Confidence.HIGH : Confidence.MEDIUM;
        }
        return failedStep ? Confidence.LOW : Confidence.MEDIUM;
    }

    private static Map<String, Object> summary(AnalysisContext ctx, List<FindingDraft> findings,
                                               Map<String, String> checks, Confidence confidence) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("confidence", confidence.name());
        s.put("checks", checks);
        s.put("findingsBySeverity", findings.stream()
                .collect(Collectors.groupingBy(f -> f.severity().name(), LinkedHashMap::new, Collectors.counting())));
        safely(ctx::diff).ifPresent(d -> s.put("api", Map.of(
                "classesBefore", d.classesBefore(), "classesAfter", d.classesAfter(),
                "removedClasses", d.removedClasses().size(), "removedMembers", d.removedMembers().size(),
                "addedClasses", d.addedClasses())));
        safely(ctx::classpath).ifPresent(cp -> s.put("classpath", Map.of(
                "method", cp.method(), "complete", cp.complete(), "jars", cp.entries().size(),
                "diagnostics", cp.diagnostics().stream().limit(10).toList())));
        safely(() -> ctx.sources().orElse(null)).ifPresent(src -> {
            Map<String, Long> external = src.externalImportedPackages();
            s.put("sources", Map.of("files", src.fileCount(),
                    "firstPartyPackages", src.firstPartyPackages().size(),
                    "topExternalPackages", external.entrySet().stream()
                            .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(25)
                            .map(e -> Map.of("package", e.getKey(), "files", e.getValue())).toList()));
        });
        safely(() -> ctx.compiledClassDirs().size()).ifPresent(n -> s.put("compiledClassDirectories", n));
        s.put("workspace", ctx.workspace().map(Object::toString).orElse("not found"));
        return s;
    }

    private static <T> java.util.Optional<T> safely(java.util.function.Supplier<T> supplier) {
        try {
            return java.util.Optional.ofNullable(supplier.get());
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    private static OptionalInt safelyInt(java.util.function.Supplier<OptionalInt> supplier) {
        return safely(supplier).orElse(OptionalInt.empty());
    }
}
