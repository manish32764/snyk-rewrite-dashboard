package com.snykrewrite.dashboard.planning.application;

import com.snykrewrite.dashboard.planning.domain.EffortModel;
import com.snykrewrite.dashboard.planning.domain.WorkItem;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Solution;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds the work-item backlog from the current state: each repository's grouped upgrade solutions (Spring Boot,
 * release trains, parent upgrades, pins - see {@link UpgradeGroupService}), upgrades that need a newer Java folded
 * into one Java-migration item, plus open source-code findings grouped by rule.
 */
@Repository
class WorkItemCatalog {

    private final JdbcClient jdbc;
    private final UpgradeGroupService fixPlans;

    WorkItemCatalog(JdbcClient jdbc, UpgradeGroupService fixPlans) {
        this.jdbc = jdbc;
        this.fixPlans = fixPlans;
    }

    List<WorkItem> upgrades(List<Long> projectIds) {
        List<WorkItem> items = new ArrayList<>();
        for (RepoFixPlan repo : fixPlans.plans(projectIds)) {
            items.addAll(workItems(repo));
        }
        return items;
    }

    /**
     * One work item per grouped solution. Solutions that need a newer Java than the repository uses are one piece
     * of work in practice - the Java move, the platform upgrades it unlocks and the jakarta rename - so they are
     * folded into a single Java-migration item.
     */
    private static List<WorkItem> workItems(RepoFixPlan repo) {
        String prefix = "U:" + repo.projectId() + "|";
        // The Java migration holds the first solutions of each chain that need the newer Java (e.g. Java 17 +
        // Spring Boot 3.x + its patch overrides); later steps (Boot 4) stay separate items that follow it.
        Map<String, Solution> byId = new LinkedHashMap<>();
        repo.solutions().forEach(s -> byId.put(s.group().id(), s));
        List<Solution> migration = repo.solutions().stream()
                .filter(Solution::needsNewerJava)
                .filter(s -> !hasNewerJavaAncestor(s, byId))
                .toList();
        Set<String> migrationIds = new HashSet<>();
        migration.forEach(s -> migrationIds.add(s.group().id()));
        int targetJava = migration.stream().mapToInt(Solution::requiredJava).max().orElse(0);
        String migrationId = "J:" + repo.projectId() + "|" + targetJava;
        java.util.function.Function<String, String> itemId = groupId ->
                groupId == null ? null : migrationIds.contains(groupId) ? migrationId : prefix + groupId;

        List<WorkItem> items = new ArrayList<>();
        Map<String, Integer> costs = new LinkedHashMap<>();
        for (Solution s : repo.solutions()) {
            UpgradeGroup g = s.group();
            var v = s.verification();
            EffortModel.Estimate estimate = EffortModel.solution(new EffortModel.UpgradeFacts(v.verdict(), v.status(),
                            v.blockers(), v.majors(),
                            g.step() == UpgradeGroup.Step.NEXT_MAJOR || FixVersionSelector.isMajorJump(g.fromVersion(), g.toVersion()),
                            false, g.kind() == UpgradeGroup.Kind.VERSION_PIN, 1),
                    g.kind().name(), g.members().size());
            costs.put(g.id(), estimate.cost());
            if (migrationIds.contains(g.id())) {
                continue;
            }
            List<String> prerequisites = g.prerequisite() == null ? List.of() : List.of(itemId.apply(g.prerequisite()));
            items.add(new WorkItem(prefix + g.id(), repo.projectId(), repo.slug(), WorkItem.Kind.UPGRADE, g.action(),
                    g.lead(), g.fromVersion(), g.toVersion(), g.members().size(), g.fixes(), estimate.cost(), v.verdict(),
                    v.analysisId(), estimate.reasons(), solution(g.kind().name(), g.step().name(), g.how(), g.members(),
                    g.notes(), s.requiredJava(), g.jakarta(), g.issueIds()), prerequisites));
        }
        if (!migration.isEmpty()) {
            items.add(javaMigration(repo, migration, migrationId, targetJava, costs, itemId));
        }
        return items;
    }

    /** Whether an earlier step in this solution's prerequisite chain already needs the newer Java. */
    private static boolean hasNewerJavaAncestor(Solution s, Map<String, Solution> byId) {
        Set<String> seen = new HashSet<>();
        String p = s.group().prerequisite();
        while (p != null && seen.add(p)) {
            Solution parent = byId.get(p);
            if (parent == null) {
                return false;
            }
            if (parent.needsNewerJava()) {
                return true;
            }
            p = parent.group().prerequisite();
        }
        return false;
    }

    private static WorkItem javaMigration(RepoFixPlan repo, List<Solution> parts, String id, int targetJava,
                                          Map<String, Integer> costs, java.util.function.Function<String, String> itemId) {
        boolean jakarta = parts.stream().anyMatch(s -> s.group().jakarta());
        int partsCost = parts.stream().mapToInt(s -> costs.getOrDefault(s.group().id(), 1)).sum();
        EffortModel.Estimate estimate = EffortModel.javaMigration(repo.javaRelease(), targetJava, jakarta, partsCost);

        Map<String, WorkItem.Member> members = new LinkedHashMap<>();
        parts.forEach(s -> s.group().members().forEach(m -> members.put(m.packageName() + "@" + m.fromVersion(),
                new WorkItem.Member(m.packageName(), m.fromVersion(), m.toVersion(), m.direct(), m.via(), m.fixes()))));
        SeverityCounts fixes = parts.stream().map(s -> s.group().fixes()).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
        List<String> headline = parts.stream().map(s -> shortName(s.group())).distinct().toList();
        String title = "Move to Java " + targetJava + " with " + String.join(", ", headline);

        List<String> how = new ArrayList<>();
        how.add("<maven.compiler.release>" + targetJava + "</maven.compiler.release>  (and the CI / runtime JDK)");
        parts.forEach(s -> how.add(s.group().how()));

        List<String> notes = new ArrayList<>();
        notes.add("OpenRewrite: org.openrewrite.java.migrate.UpgradeToJava" + targetJava);
        parts.stream().filter(s -> s.group().kind() == UpgradeGroup.Kind.SPRING_BOOT).findFirst().ifPresent(s -> {
            var v = com.snykrewrite.dashboard.shared.domain.ArtifactVersion.of(s.group().toVersion());
            notes.add("OpenRewrite: org.openrewrite.java.spring.boot" + v.major() + ".UpgradeSpringBoot_" + v.major() + "_" + v.minor());
        });
        if (jakarta) {
            notes.add("OpenRewrite: org.openrewrite.java.migrate.jakarta.JavaxMigrationToJakarta (javax.* → jakarta.*)");
        }
        parts.forEach(s -> notes.addAll(s.group().notes()));

        Set<String> partIds = new HashSet<>();
        parts.forEach(s -> partIds.add(s.group().id()));
        List<String> prerequisites = parts.stream().map(s -> s.group().prerequisite()).filter(Objects::nonNull)
                .filter(p -> !partIds.contains(p)).map(itemId).distinct().toList();
        var worst = parts.stream().map(Solution::verification)
                .filter(v -> v.verdict() != null).max(java.util.Comparator.comparingInt(v -> switch (v.verdict()) {
                    case "COMPATIBLE" -> 0;
                    case "REVIEW" -> 1;
                    default -> 2;
                }));
        return new WorkItem(id, repo.projectId(), repo.slug(), WorkItem.Kind.UPGRADE, title,
                "java", repo.javaRelease() == null ? "unknown" : String.valueOf(repo.javaRelease()), String.valueOf(targetJava),
                members.size(), fixes, estimate.cost(), worst.map(UpgradeGroupService.Verification::verdict).orElse(null),
                worst.map(UpgradeGroupService.Verification::analysisId).orElse(null), estimate.reasons(),
                new WorkItem.Solution("JAVA_MIGRATION", "NEXT_MAJOR", String.join("\n", how), List.copyOf(members.values()),
                        notes, targetJava, jakarta, parts.stream().flatMap(s -> s.group().issueIds().stream()).distinct().sorted().toList()),
                prerequisites);
    }

    private static String shortName(UpgradeGroup g) {
        String name = switch (g.kind()) {
            case SPRING_BOOT -> "Spring Boot";
            default -> {
                var train = com.snykrewrite.dashboard.upgrade.grouping.ReleaseTrainCatalog.known(
                        com.snykrewrite.dashboard.shared.domain.PackageCoordinate.parse(g.lead(), "maven"));
                yield train.map(com.snykrewrite.dashboard.upgrade.grouping.ReleaseTrain::displayName).orElse(g.lead());
            }
        };
        return name + " " + g.toVersion();
    }

    private static WorkItem.Solution solution(String type, String step, String how, List<UpgradeGroup.Member> members,
                                              List<String> notes, Integer requiredJava, boolean jakarta, List<Long> issueIds) {
        return new WorkItem.Solution(type, step, how, members.stream()
                .map(m -> new WorkItem.Member(m.packageName(), m.fromVersion(), m.toVersion(), m.direct(), m.via(), m.fixes()))
                .toList(), notes, requiredJava, jakarta, issueIds);
    }

    List<WorkItem> codeFixes(List<Long> projectIds) {
        return jdbc.sql("""
                        SELECT i.project_id, pr.slug, coalesce(i.rule_id, i.title) AS rule, min(i.title) AS title,
                               count(*) FILTER (WHERE i.severity = 'CRITICAL') AS c,
                               count(*) FILTER (WHERE i.severity = 'HIGH') AS h,
                               count(*) FILTER (WHERE i.severity = 'MEDIUM') AS m,
                               count(*) FILTER (WHERE i.severity = 'LOW') AS l
                        FROM issue i JOIN project pr ON pr.id = i.project_id
                        WHERE i.status = 'OPEN' AND i.issue_type = 'CODE'
                          AND (cardinality(:ids::bigint[]) = 0 OR i.project_id = ANY (:ids::bigint[]))
                        GROUP BY i.project_id, pr.slug, coalesce(i.rule_id, i.title)
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query((rs, n) -> {
                    SeverityCounts fixes = new SeverityCounts(rs.getInt("c"), rs.getInt("h"), rs.getInt("m"), rs.getInt("l"));
                    EffortModel.Estimate e = EffortModel.codeFix(fixes.total(), fixes.critical() + fixes.high());
                    return new WorkItem("C:" + rs.getLong("project_id") + "|" + rs.getString("rule"), rs.getLong("project_id"),
                            rs.getString("slug"), WorkItem.Kind.CODE_FIX, rs.getString("title"), rs.getString("rule"),
                            null, null, 0, fixes, e.cost(), null, null, e.reasons());
                })
                .list();
    }

    record OpenTotals(long projectId, String slug, SeverityCounts open) {
    }

    List<OpenTotals> openTotals(List<Long> projectIds) {
        return jdbc.sql("""
                        SELECT project_id, slug, open_critical, open_high, open_medium, open_low FROM project_risk_summary
                        WHERE cardinality(:ids::bigint[]) = 0 OR project_id = ANY (:ids::bigint[])
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query((rs, n) -> new OpenTotals(rs.getLong(1), rs.getString(2),
                        new SeverityCounts(rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6))))
                .list();
    }

}
