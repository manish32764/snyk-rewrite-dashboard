package com.snykrewrite.dashboard.advisor.application;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Solution;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService.UpgradeImpact;
import com.snykrewrite.dashboard.upgrade.application.UpgradeImpactService.UpgradeImpactRequest;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds the prompt for a Claude review of a repository's fix plan: the computed steps in roadmap order with all
 * evidence the dashboard has (jars and how they arrive, vulnerability counts before / after, compatibility
 * findings with source locations, Java level), Claude's mandate (inspect the code, decide per step, own the final
 * approach) and the exact answer format the dashboard parses.
 */
@Component
public class FixPlanReviewPrompt {

    public enum Scope { CURRENT_LINES, ALL }

    /** One numbered step as sent to Claude; maps Claude's per-step decision back to a solution. */
    public record Step(int step, String groupId, String action) {
    }

    public record Built(String prompt, List<Step> steps) {
    }

    /** Token guard-rails: the agent can read the code itself; the prompt carries only the strongest evidence. */
    private static final int MAX_FINDINGS_PER_STEP = 6;
    private static final int MAX_FINDING_CHARS = 220;
    private static final java.util.Set<String> COLLAPSED_KINDS = java.util.Set.of("MISSING_TRANSITIVE_CLASS", "API_REMOVED_UNUSED");

    private final JdbcClient jdbc;
    private final UpgradeImpactService impacts;

    FixPlanReviewPrompt(JdbcClient jdbc, UpgradeImpactService impacts) {
        this.jdbc = jdbc;
        this.impacts = impacts;
    }

    /** Roadmap order, identical to the Fix plan view: current lines, Java migration, next majors, pins. */
    public static List<Solution> roadmap(RepoFixPlan plan) {
        List<Solution> s = plan.solutions();
        List<Solution> out = new ArrayList<>();
        s.stream().filter(x -> !x.needsNewerJava() && x.group().step() == UpgradeGroup.Step.IN_LINE && x.group().kind() != UpgradeGroup.Kind.VERSION_PIN).forEach(out::add);
        s.stream().filter(Solution::needsNewerJava).forEach(out::add);
        s.stream().filter(x -> !x.needsNewerJava() && x.group().step() == UpgradeGroup.Step.NEXT_MAJOR && x.group().kind() != UpgradeGroup.Kind.VERSION_PIN).forEach(out::add);
        s.stream().filter(x -> !x.needsNewerJava() && x.group().kind() == UpgradeGroup.Kind.VERSION_PIN).forEach(out::add);
        return out;
    }

    public static boolean inScope(Solution s, Scope scope) {
        return scope == Scope.ALL || !s.needsNewerJava() && s.group().step() == UpgradeGroup.Step.IN_LINE;
    }

    public Built build(RepoFixPlan plan, Scope scope, String buildTool, List<String> buildFiles) {
        List<Solution> ordered = roadmap(plan);
        List<Step> steps = new ArrayList<>();
        Map<String, Integer> numberOf = new HashMap<>();
        int n = 0;
        for (Solution s : ordered) {
            n++;
            numberOf.put(s.group().id(), n);
            if (inScope(s, scope)) {
                steps.add(new Step(n, s.group().id(), s.group().action()));
            }
        }
        Map<String, UpgradeImpact> impact = impactsOf(ordered.stream().filter(s -> inScope(s, scope)).toList());
        Map<Long, List<String>> findings = findingsOf(ordered.stream().filter(s -> inScope(s, scope))
                .map(s -> s.verification().analysisId()).filter(Objects::nonNull).distinct().toList());

        StringBuilder p = new StringBuilder();
        p.append("# Task: review and finalise the dependency upgrade plan for repository `").append(plan.slug()).append("`\n\n")
                .append("You are a principal Java engineer. The current working directory is the repository's source code. ")
                .append("A security dashboard grouped this repository's open Snyk vulnerabilities into upgrade steps (below). ")
                .append("Those steps come from rules and scanner data, not from reading this code. **You make the final decision**: ")
                .append("inspect the code base, then accept, adjust, defer or reject each step and produce the final upgrade approach.\n\n")
                .append("Rules:\n")
                .append("- Read-only: do not modify any file. Use Read, Grep and Glob to inspect the code and build files.\n")
                .append("- Check the build files first (").append(buildTool == null ? "Maven/Gradle" : buildTool.toLowerCase())
                .append("): parent POM / Boot version, version properties, <dependencyManagement>, explicit <version> tags that would ")
                .append("override a BOM, and which module declares what.\n")
                .append("- For each step, find where the code uses the APIs of the jars that change (grep imports / packages) and ")
                .append("judge whether the new versions break that code. Cite files and lines.\n")
                .append("- Consider order and coupling (e.g. Spring Boot manages Spring, Jackson, Netty, Tomcat versions; a train must ")
                .append("move together), the project's Java level, and what the dashboard's compatibility findings say.\n")
                .append("- Prefer the least disruptive change that removes the vulnerabilities. If a better target version or an ")
                .append("additional step is needed, say so.\n")
                .append("- Evidence levels: the dashboard's binary check (javap API diff + jdeps + resolved classpath) proves whether ")
                .append("removed or changed classes / methods are linked by this code or by other jars, and the Java level. It does NOT ")
                .append("cover behaviour changes (defaults, config keys, protocol / security fixes). For every step say what is still ")
                .append("unverified and the concrete test or check that would prove it.\n")
                .append("- Be concrete and brief. No generic advice.\n\n");

        p.append("## Repository facts\n")
                .append("- Java release: ").append(plan.javaRelease() == null ? "unknown" : plan.javaRelease())
                .append(plan.javaSource() == null ? "" : " (from " + plan.javaSource() + ")").append('\n')
                .append("- Build tool: ").append(buildTool == null ? "unknown" : buildTool).append('\n')
                .append("- Build files: ").append(buildFiles.isEmpty() ? "(none found)" : String.join(", ", buildFiles.stream().limit(40).toList()))
                .append('\n')
                .append("- Open dependency vulnerabilities: ").append(fmt(plan.openNow())).append(" (critical/high/medium/low); the plan fixes ")
                .append(fmt(plan.fixable())).append('\n');
        if (!plan.noFix().isEmpty()) {
            p.append("- No fixed release exists for: ");
            plan.noFix().stream().limit(15).forEach(u -> p.append(u.packageName()).append('@').append(u.installedVersion()).append("; "));
            p.append('\n');
        }
        p.append('\n');

        p.append("## Steps to review (").append(scope == Scope.ALL ? "the whole roadmap" : "current lines only - no Java change").append(")\n\n");
        for (Solution s : ordered) {
            if (!inScope(s, scope)) {
                continue;
            }
            UpgradeGroup g = s.group();
            p.append("### Step ").append(numberOf.get(g.id())).append(": ").append(g.action()).append('\n')
                    .append("- Kind: ").append(g.kind()).append(", ").append(g.step() == UpgradeGroup.Step.IN_LINE ? "same major line" : "next major")
                    .append(g.jakarta() ? ", crosses javax -> jakarta" : "")
                    .append(s.requiredJava() != null ? ", needs Java " + s.requiredJava() + "+" : "").append('\n')
                    .append("- Change: ").append(g.lead()).append(' ').append(g.fromVersion()).append(" -> ").append(g.toVersion()).append('\n')
                    .append("- Proposed build edit: `").append(g.how().replace('\n', ' ')).append("`\n");
            if (g.prerequisite() != null && numberOf.containsKey(g.prerequisite())) {
                p.append("- Comes after step ").append(numberOf.get(g.prerequisite())).append('\n');
            }
            p.append("- Fixes (critical/high/medium/low): ").append(fmt(g.fixes())).append('\n')
                    .append("- Vulnerable jars it fixes:\n");
            g.members().forEach(m -> {
                p.append("  - ").append(m.packageName()).append(' ').append(m.fromVersion()).append(" -> ")
                        .append(m.toVersion() == null ? "(moves with its parent)" : m.toVersion())
                        .append(m.direct() ? ", declared directly" : m.via() != null ? ", arrives through " + m.via() : ", transitive");
                UpgradeImpact i = m.toVersion() == null ? null : impact.get(key(m.packageName(), m.fromVersion(), m.toVersion()));
                if (i != null && i.current() != null && i.target() != null) {
                    p.append("; known vulns ").append(fmt(i.current())).append(" -> ").append(fmt(i.target()));
                    if (!i.introduced().isEmpty()) {
                        p.append(" (target introduces ").append(String.join(", ", i.introduced().stream().limit(5).toList())).append(')');
                    }
                }
                p.append('\n');
            });
            var v = s.verification();
            if (v.verdict() != null) {
                long jarChanges = g.members().stream().filter(m -> m.toVersion() != null).count();
                p.append("- Dashboard binary check (javap/jdeps/classpath), ").append(v.analysedMembers()).append(" of ").append(jarChanges)
                        .append(" jar change(s) analysed: ").append(v.verdict())
                        .append(", ").append(v.blockers()).append(" blocker(s), ").append(v.majors()).append(" warning(s)\n");
                List<String> f = findings.getOrDefault(v.analysisId(), List.of());
                f.forEach(line -> p.append("  - ").append(line).append('\n'));
            } else {
                p.append("- Not analysed by the dashboard's compatibility engine.\n");
            }
            if (!g.notes().isEmpty()) {
                p.append("- Notes: ").append(String.join(" ", g.notes())).append('\n');
            }
            p.append('\n');
        }
        List<Solution> later = ordered.stream().filter(s -> !inScope(s, scope)).toList();
        if (!later.isEmpty()) {
            p.append("## Later steps (context only, not to review now)\n");
            later.forEach(s -> p.append("- Step ").append(numberOf.get(s.group().id())).append(": ").append(s.group().action()).append('\n'));
            p.append('\n');
        }

        p.append("""
                ## Answer format (strict)
                Reply with a Markdown report with exactly these sections:
                ## Verdict
                (2-4 sentences: is the plan sound for this code base, and the overall risk)
                ## Final upgrade approach
                (numbered list in the order to do it; each item = what to change, in which build file, and why)
                ## Code changes required
                (file:line references and the change needed, per step; say "none" when none)
                ## Risks and how to verify
                (what could break at runtime, and the tests / commands to run)

                Then end with ONE fenced ```json block, nothing after it, matching:
                {"summary": string, "overallRisk": "LOW"|"MEDIUM"|"HIGH",
                 "steps": [{"step": number, "decision": "ACCEPT"|"ADJUST"|"DEFER"|"REJECT", "targetVersion": string|null,
                            "reason": string, "unverified": string, "codeChanges": [{"file": string, "line": number|null, "change": string}],
                            "tests": [string]}],
                 "finalOrder": [number], "additionalSteps": [{"title": string, "why": string}]}
                Include every reviewed step number in "steps". Use ADJUST with targetVersion when you would pick a different version.
                """);
        return new Built(p.toString(), steps);
    }

    private Map<String, UpgradeImpact> impactsOf(List<Solution> solutions) {
        Map<String, UpgradeImpactRequest> requests = new LinkedHashMap<>();
        solutions.forEach(s -> s.group().members().stream().filter(m -> m.toVersion() != null)
                .forEach(m -> requests.putIfAbsent(key(m.packageName(), m.fromVersion(), m.toVersion()),
                        new UpgradeImpactRequest(m.packageName(), m.fromVersion(), m.toVersion()))));
        Map<String, UpgradeImpact> out = new HashMap<>();
        if (requests.isEmpty()) {
            return out;
        }
        try {
            impacts.assessAll(List.copyOf(requests.values()))
                    .forEach(i -> out.put(key(i.packageName(), i.fromVersion(), i.toVersion()), i));
        } catch (RuntimeException ignored) {
            // counts are helpful context, never a reason not to review
        }
        return out;
    }

    private Map<Long, List<String>> findingsOf(List<Long> analysisIds) {
        Map<Long, List<String>> out = new HashMap<>();
        if (analysisIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT analysis_id, severity, kind, symbol, detail, location FROM (
                            SELECT f.*, row_number() OVER (PARTITION BY f.analysis_id ORDER BY
                                CASE f.severity WHEN 'BLOCKER' THEN 0 WHEN 'MAJOR' THEN 1 WHEN 'MINOR' THEN 2 ELSE 3 END, f.id) AS rn
                            FROM compatibility_finding f WHERE f.analysis_id = ANY (:ids::bigint[])) x
                        WHERE rn <= :max ORDER BY analysis_id, rn
                        """)
                .param("ids", analysisIds.toArray(Long[]::new))
                .param("max", MAX_FINDINGS_PER_STEP)
                .query(rs -> {
                    long analysis = rs.getLong("analysis_id");
                    String kind = rs.getString("kind");
                    List<String> lines = out.computeIfAbsent(analysis, k -> new ArrayList<>());
                    // Token economy: one line per repetitive kind ("missing transitive classes: kotlin.*, android.* ...").
                    if (COLLAPSED_KINDS.contains(kind)) {
                        String prefix = rs.getString("severity") + " " + kind + ": ";
                        for (int i = 0; i < lines.size(); i++) {
                            if (lines.get(i).startsWith(prefix)) {
                                if (lines.get(i).length() < MAX_FINDING_CHARS) {
                                    lines.set(i, lines.get(i) + ", " + rs.getString("symbol"));
                                }
                                return;
                            }
                        }
                        lines.add(prefix + rs.getString("symbol"));
                        return;
                    }
                    if (lines.size() >= MAX_FINDINGS_PER_STEP) {
                        return;
                    }
                    String line = rs.getString("severity") + " " + kind + ": " + rs.getString("symbol")
                            + " - " + rs.getString("detail") + (rs.getString("location") == null ? "" : " @ " + rs.getString("location"));
                    line = line.replace('\n', ' ');
                    lines.add(line.length() > MAX_FINDING_CHARS ? line.substring(0, MAX_FINDING_CHARS) + "…" : line);
                });
        return out;
    }

    private static String key(String pkg, String from, String to) {
        return pkg + "|" + from + "|" + to;
    }

    private static String fmt(SeverityCounts c) {
        return c.critical() + "/" + c.high() + "/" + c.medium() + "/" + c.low();
    }
}
