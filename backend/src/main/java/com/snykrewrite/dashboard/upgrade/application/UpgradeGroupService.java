package com.snykrewrite.dashboard.upgrade.application;

import com.snykrewrite.dashboard.compatibility.application.PlannedJava;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.application.ProjectJavaLevels.JavaLevel;
import com.snykrewrite.dashboard.upgrade.grouping.Constraints;
import com.snykrewrite.dashboard.upgrade.grouping.JavaBaselines;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformBom;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGrouper;
import com.snykrewrite.dashboard.upgrade.grouping.VulnerableDependency;
import com.snykrewrite.dashboard.upgrade.grouping.VulnerableIssue;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Use case: "what should this repository change to get rid of its vulnerabilities?" - the repository's open
 * dependency vulnerabilities grouped into a few solutions by {@link UpgradeGrouper}, each enriched with the
 * compatibility verdicts already computed and with whether it needs a newer Java than the repository uses.
 */
@Service
public class UpgradeGroupService {

    private static final Pattern UPGRADE_PATH = Pattern.compile("^(\\S+)\\s+(\\S+)\\s*->\\s*(\\S+)\\s*$");

    private final JdbcClient jdbc;
    private final UpgradeGrouper grouper;
    private final ProjectJavaLevels javaLevels;

    public UpgradeGroupService(JdbcClient jdbc, PlatformBom boot, ProjectJavaLevels javaLevels,
                               com.snykrewrite.dashboard.upgrade.grouping.SpringCloudReleases cloud,
                               com.snykrewrite.dashboard.upgrade.grouping.ArtifactVersions versions) {
        this.jdbc = jdbc;
        this.grouper = new UpgradeGrouper(boot, versions, cloud);
        this.javaLevels = javaLevels;
    }

    /** What the compatibility engine already knows about one group's change (worst member wins). */
    public record Verification(Long analysisId, String status, String verdict, int blockers, int majors,
                               Integer requiredJava, int analysedMembers, List<JarCheck> checks) {
        static final Verification NONE = new Verification(null, null, null, 0, 0, null, 0, List.of());
    }

    /** One jar's binary check within a step: a Boot migration moves dozens of jars, each with its own answer. */
    public record JarCheck(String packageName, String fromVersion, String toVersion, long analysisId, String status,
                           String verdict, int blockers, int majors) {
    }

    public record Solution(UpgradeGroup group, Verification verification, Integer requiredJava, boolean needsNewerJava) {
    }

    /** @param bootVersion Spring Boot version used today, null for non-Boot repositories */
    public record RepoFixPlan(long projectId, String slug, Integer javaRelease, String javaSource, String bootVersion,
                              List<Solution> solutions, List<UpgradeGrouper.Unfixed> noFix, SeverityCounts openNow,
                              SeverityCounts fixable) {
    }

    /**
     * The team's decisions for one repository: the Java release it will run on and the Spring Boot release it moves
     * to ({@link Constraints#STAY} = keep today's). Both null = the plan without limits.
     */
    public record Scenario(Integer java, String boot) {
        public static final Scenario NONE = new Scenario(null, null);

        public boolean isNone() {
            return java == null && (boot == null || boot.isBlank());
        }

        Constraints constraints() {
            return isNone() ? Constraints.NONE : new Constraints(java, boot == null || boot.isBlank() ? null : boot, false);
        }
    }

    public RepoFixPlan plan(long projectId) {
        return plan(projectId, Scenario.NONE);
    }

    public RepoFixPlan plan(long projectId, Scenario scenario) {
        return plans(List.of(projectId), scenario).stream().findFirst()
                .orElseGet(() -> new RepoFixPlan(projectId, null, null, null, null, List.of(), List.of(), SeverityCounts.ZERO, SeverityCounts.ZERO));
    }

    // ------------------------------------------------------------------------------------------- decision options

    /**
     * One Spring Boot choice under one Java choice.
     *
     * @param target       Boot version to move to, or {@link Constraints#STAY}
     * @param allowed      runs on the chosen Java; when false {@code fixable} is what it would fix with {@code requiredJava}
     * @param byBoot       fixed by the Boot upgrade itself (everything else: overrides and other libraries)
     */
    public record BootChoice(String target, String label, String kind, int requiredJava, boolean allowed, boolean jakarta,
                             SeverityCounts fixable, SeverityCounts byBoot, int changes) {
    }

    /** @param unlocks the fixes that need this Java release: the only reason to offer it */
    public record JavaChoice(int release, boolean current, SeverityCounts fixable, String bestBoot, List<BootChoice> boot,
                             List<String> unlocks) {
    }

    /** @param javaAssumed true when the repository's Java level is unknown and {@code javaNow} is a guess */
    public record Scenarios(long projectId, String slug, int javaNow, boolean javaAssumed, String javaSource, Integer javaTarget, String bootTarget, String bootNow,
                            SeverityCounts openNow, SeverityCounts bestFixable, List<JavaChoice> java) {
    }

    private static final List<Integer> JAVA_TARGETS = List.of(17, 21, 25);
    private static final String BOOT = "org.springframework.boot:spring-boot";

    /** What every combination of Java release and Spring Boot release fixes: the numbers behind each decision. */
    public Scenarios scenarios(long projectId) {
        Repo repo = load(List.of(projectId)).get(projectId);
        if (repo == null) {
            return new Scenarios(projectId, null, 8, true, null, null, null, null, SeverityCounts.ZERO, SeverityCounts.ZERO, List.of());
        }
        List<VulnerableDependency> deps = repo.dependencies();
        JavaLevel level = javaLevels.of(List.of(projectId)).getOrDefault(projectId, new JavaLevel(null, null));
        int javaNow = level.release() == null ? 8 : level.release();
        // The step-by-step path lists every Boot release worth choosing (latest on the line, then each major).
        UpgradeGrouper.Result unbounded = grouper.group(deps, Constraints.NONE);
        String bootNow = unbounded.bootVersion();
        List<UpgradeGroup> bootSteps = unbounded.groups().stream().filter(g -> g.kind() == UpgradeGroup.Kind.SPRING_BOOT).toList();
        SeverityCounts open = SeverityCounts.of(deps.stream().flatMap(d -> d.issues().stream()).map(VulnerableIssue::severity).toList());

        List<Integer> releases = new ArrayList<>();
        releases.add(javaNow);
        JAVA_TARGETS.stream().filter(j -> j > javaNow).forEach(releases::add);
        Map<String, SeverityCounts[]> memo = new HashMap<>();
        java.util.function.BiFunction<Integer, String, SeverityCounts[]> run = (j, b) -> memo.computeIfAbsent(j + "|" + b, k -> {
            UpgradeGrouper.Result r = grouper.group(deps, new Constraints(j, b, false));
            SeverityCounts all = r.groups().stream().map(UpgradeGroup::fixes).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
            SeverityCounts byBoot = r.groups().stream().filter(g -> g.kind() == UpgradeGroup.Kind.SPRING_BOOT)
                    .map(UpgradeGroup::fixes).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
            return new SeverityCounts[]{all, byBoot, new SeverityCounts(r.groups().size(), 0, 0, 0)};
        });

        List<JavaChoice> choices = new ArrayList<>();
        SeverityCounts best = SeverityCounts.ZERO;
        for (int j : releases) {
            List<BootChoice> boots = new ArrayList<>();
            if (bootNow != null) {
                SeverityCounts[] stay = run.apply(j, Constraints.STAY);
                boots.add(new BootChoice(Constraints.STAY, "Stay on " + bootNow, "STAY", 0, true, false, stay[0], stay[1], stay[2].critical()));
                for (UpgradeGroup step : bootSteps) {
                    String target = step.toVersion();
                    int required = JavaBaselines.requiredJava(PackageCoordinate.parse(BOOT, PackageCoordinate.MAVEN), target).orElse(8);
                    boolean allowed = required <= j;
                    SeverityCounts[] r = run.apply(allowed ? j : Math.max(j, required), target);
                    boolean jakarta = ArtifactVersion.of(bootNow).major() < 3 && ArtifactVersion.of(target).major() >= 3;
                    boots.add(new BootChoice(target, "Spring Boot " + target, step.step().name(), required, allowed, jakarta,
                            r[0], r[1], r[2].critical()));
                }
            }
            SeverityCounts fixable;
            String bestBoot = null;
            if (boots.isEmpty()) {
                fixable = run.apply(j, null)[0];
            } else {
                BootChoice top = boots.stream().filter(BootChoice::allowed)
                        .max(Comparator.comparingInt((BootChoice b) -> b.fixable().weightedScore())).orElseThrow();
                fixable = top.fixable();
                bestBoot = top.target();
            }
            if (fixable.weightedScore() > best.weightedScore()) {
                best = fixable;
            }
            choices.add(new JavaChoice(j, j == javaNow, fixable, bestBoot, boots, List.of()));
        }
        // A newer Java is offered only when a recommended fix needs it - i.e. it fixes more than the release below it.
        List<JavaChoice> offered = new ArrayList<>();
        for (JavaChoice c : choices) {
            JavaChoice prev = offered.isEmpty() ? null : offered.getLast();
            if (prev == null || c.current()) {
                offered.add(c);
            } else if (c.fixable().weightedScore() > prev.fixable().weightedScore()) {
                offered.add(new JavaChoice(c.release(), false, c.fixable(), c.bestBoot(), c.boot(),
                        unlocks(deps, c.release(), c.bestBoot(), prev.release())));
            }
        }
        choices = offered;
        record Decided(Integer java, String boot) {
        }
        Decided decided = jdbc.sql("SELECT target_java_release, target_boot_version FROM project WHERE id = ?").param(projectId)
                .query((rs, n) -> new Decided((Integer) rs.getObject(1), rs.getString(2))).optional().orElse(new Decided(null, null));
        return new Scenarios(projectId, repo.slug, javaNow, level.release() == null, level.source(), decided.java(), decided.boot(), bootNow, open, best, choices);
    }

    /** What in the plan for {@code java} needs more than {@code below}: the jars that justify the Java upgrade. */
    private List<String> unlocks(List<VulnerableDependency> deps, int java, String boot, int below) {
        return grouper.group(deps, new Constraints(java, boot, false)).groups().stream()
                .filter(g -> g.requiredJava() != null && g.requiredJava() > below
                        || g.kind() == UpgradeGroup.Kind.SPRING_BOOT && JavaBaselines.requiredJava(
                                PackageCoordinate.parse(BOOT, PackageCoordinate.MAVEN), g.toVersion()).orElse(8) > below)
                .map(g -> (g.kind() == UpgradeGroup.Kind.SPRING_BOOT ? "Spring Boot " + g.toVersion()
                        : g.action().replaceFirst("^(Patch|Upgrade|Move|Pin|Migrate to) ", "")) + " (" + g.fixes().total() + " fixed)")
                .limit(6).toList();
    }

    public List<RepoFixPlan> plans(List<Long> projectIds) {
        return plans(projectIds, Scenario.NONE);
    }

    public List<RepoFixPlan> plans(List<Long> projectIds, Scenario scenario) {
        Map<Long, Repo> repos = load(projectIds);
        if (repos.isEmpty()) {
            return List.of();
        }
        List<Long> ids = List.copyOf(repos.keySet());
        Map<Long, JavaLevel> java = javaLevels.of(ids);
        Map<Long, List<AnalysisRow>> analyses = analyses(ids);
        Map<Long, Integer> planned = plannedJava(ids, java, scenario.constraints());

        // Grouping may resolve BOMs remotely on first use: repositories are grouped concurrently.
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<RepoFixPlan>> futures = repos.values().stream()
                    .map(r -> executor.submit(() -> build(r, java.getOrDefault(r.id, new JavaLevel(null, null)),
                            analyses.getOrDefault(r.id, List.<AnalysisRow>of()).stream().map(a -> a.onJava(planned.get(r.id))).toList(),
                            scenario.constraints())))
                    .toList();
            List<RepoFixPlan> out = new ArrayList<>();
            for (Future<RepoFixPlan> f : futures) {
                try {
                    out.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted", e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
            out.sort(Comparator.comparing(RepoFixPlan::slug));
            return out;
        }
    }

    private RepoFixPlan build(Repo repo, JavaLevel java, List<AnalysisRow> analyses, Constraints constraints) {
        UpgradeGrouper.Result result = grouper.group(repo.dependencies(), constraints);
        List<Solution> solutions = result.groups().stream().map(g -> {
            Verification v = verify(g, analyses);
            Integer required = max(g.requiredJava(), v.requiredJava());
            boolean newer = required != null && (java.release() == null ? required >= 17 : required > java.release());
            return new Solution(g, v, required, newer);
        }).toList();
        SeverityCounts open = SeverityCounts.of(repo.dependencies().stream()
                .flatMap(d -> d.issues().stream()).map(VulnerableIssue::severity).toList());
        SeverityCounts fixable = solutions.stream().map(s -> s.group().fixes()).reduce(SeverityCounts.ZERO, SeverityCounts::plus);
        return new RepoFixPlan(repo.id, repo.slug, java.release(), java.source(), result.bootVersion(), solutions, result.noFix(), open, fixable);
    }

    /** Matches each change to an analysis: same from-version, and the same target or target line. */
    private static Verification verify(UpgradeGroup g, List<AnalysisRow> analyses) {
        List<AnalysisRow> matched = new ArrayList<>();
        List<String[]> changes = new ArrayList<>();
        changes.add(new String[]{g.lead(), g.fromVersion(), g.toVersion()});
        if (g.kind() == UpgradeGroup.Kind.BOOT_PROPERTY) {
            // An override is a patch on top of what the Boot release ships: only that change is evidence. An analysis
            // from the version installed today also covers the Boot move, which is the Boot step, not this one.
            g.members().stream().filter(m -> m.toVersion() != null)
                    .forEach(m -> changes.add(new String[]{m.packageName(), g.fromVersion(), m.toVersion()}));
        } else {
            g.members().forEach(m -> changes.add(new String[]{m.packageName(), m.fromVersion(), m.toVersion()}));
        }
        for (String[] c : changes) {
            if (c[2] == null) {
                continue;
            }
            ArtifactVersion to = ArtifactVersion.of(c[2]);
            analyses.stream()
                    .filter(a -> a.pkg.equals(c[0]) && a.from.equals(c[1]))
                    .filter(a -> a.to.equals(c[2]) || ArtifactVersion.of(a.to).sameLine(to))
                    .min(Comparator.comparing((AnalysisRow a) -> a.to.equals(c[2]) ? 0 : 1))
                    .ifPresent(matched::add);
        }
        if (matched.isEmpty()) {
            return Verification.NONE;
        }
        AnalysisRow worst = matched.stream().max(Comparator.comparingInt(a -> rank(a.verdict))).orElseThrow();
        return new Verification(worst.id, worst.status, "COMPLETED".equals(worst.status) ? worst.verdict : null,
                matched.stream().mapToInt(a -> a.blockers).max().orElse(0),
                matched.stream().mapToInt(a -> a.majors).max().orElse(0),
                matched.stream().map(a -> a.requiredJava).filter(Objects::nonNull).max(Integer::compare).orElse(null),
                (int) matched.stream().map(a -> a.id).distinct().count(),
                matched.stream().distinct()
                        .sorted(Comparator.comparingInt((AnalysisRow a) -> -rank(a.verdict)).thenComparing(a -> a.pkg))
                        .map(a -> new JarCheck(a.pkg, a.from, a.to, a.id, a.status, a.verdict, a.blockers, a.majors))
                        .toList());
    }

    private static int rank(String verdict) {
        if (verdict == null) {
            return 1;
        }
        return switch (verdict) {
            case "COMPATIBLE" -> 0;
            case "REVIEW" -> 2;
            default -> 3;
        };
    }

    private static Integer max(Integer a, Integer b) {
        if (a == null) {
            return b;
        }
        return b == null ? a : Integer.valueOf(Math.max(a, b));
    }

    // ----------------------------------------------------------------------------------------------- loading

    private static final class Repo {
        final long id;
        final String slug;
        final Map<String, DepBuilder> deps = new LinkedHashMap<>();

        Repo(long id, String slug) {
            this.id = id;
            this.slug = slug;
        }

        List<VulnerableDependency> dependencies() {
            return deps.values().stream().map(DepBuilder::build).toList();
        }
    }

    private static final class DepBuilder {
        final PackageCoordinate pkg;
        final String version;
        boolean direct;
        final Set<String> modules = new HashSet<>();
        final List<VulnerableIssue> issues = new ArrayList<>();

        DepBuilder(PackageCoordinate pkg, String version) {
            this.pkg = pkg;
            this.version = version;
        }

        VulnerableDependency build() {
            return new VulnerableDependency(pkg, version, direct, modules, issues);
        }
    }

    private Map<Long, Repo> load(List<Long> projectIds) {
        Map<Long, Repo> repos = new LinkedHashMap<>();
        jdbc.sql("""
                        WITH latest AS (
                            SELECT DISTINCT ON (project_id) id, project_id FROM scan_snapshot
                            WHERE covers_dependencies AND (cardinality(:ids::bigint[]) = 0 OR project_id = ANY (:ids::bigint[]))
                            ORDER BY project_id, scanned_at DESC, id DESC)
                        SELECT i.project_id, pr.slug, i.id, i.module, i.severity, p.namespace, p.name,
                               o.installed_version, o.recommended_version, o.fixed_versions, o.is_direct,
                               o.introduced_through, o.upgrade_path
                        FROM issue i
                        JOIN latest l ON l.project_id = i.project_id
                        JOIN project pr ON pr.id = i.project_id
                        JOIN issue_observation o ON o.issue_id = i.id AND o.snapshot_id = i.last_seen_snapshot_id
                        JOIN software_package p ON p.id = i.package_id
                        WHERE i.status = 'OPEN' AND i.issue_type = 'DEPENDENCY' AND o.installed_version IS NOT NULL
                          AND p.ecosystem = 'maven'
                        ORDER BY i.project_id, i.id
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query(rs -> {
                    long projectId = rs.getLong("project_id");
                    Repo repo = repos.computeIfAbsent(projectId, id -> {
                        try {
                            return new Repo(id, rs.getString("slug"));
                        } catch (SQLException e) {
                            throw new IllegalStateException(e);
                        }
                    });
                    PackageCoordinate pkg = PackageCoordinate.maven(rs.getString("namespace"), rs.getString("name"));
                    String installed = rs.getString("installed_version");
                    DepBuilder dep = repo.deps.computeIfAbsent(pkg.displayName() + "@" + installed, k -> new DepBuilder(pkg, installed));
                    boolean direct = Boolean.TRUE.equals(rs.getObject("is_direct"));
                    dep.direct |= direct;
                    dep.modules.add(rs.getString("module"));

                    String through = null;
                    String throughVersion = null;
                    String parentFix = null;
                    String introduced = rs.getString("introduced_through");
                    if (!direct && introduced != null && introduced.lastIndexOf('@') > 0) {
                        through = introduced.substring(0, introduced.lastIndexOf('@')).trim();
                        throughVersion = introduced.substring(introduced.lastIndexOf('@') + 1).trim();
                        String path = rs.getString("upgrade_path");
                        Matcher m = path == null ? null : UPGRADE_PATH.matcher(path.trim());
                        if (m != null && m.matches() && m.group(1).equals(through)) {
                            parentFix = m.group(3);
                        }
                    }
                    dep.issues.add(new VulnerableIssue(rs.getLong("id"),
                            Severity.parse(rs.getString("severity")).orElse(Severity.LOW),
                            strings(rs.getArray("fixed_versions")), rs.getString("recommended_version"),
                            through, throughVersion, parentFix));
                });
        return repos;
    }

    private record AnalysisRow(long id, String pkg, String from, String to, String status, String verdict,
                               Integer requiredJava, int blockers, int majors, int javaBlockers) {

        /** The analysis as it stands once the repository runs on {@code planned}: a met Java requirement is no blocker. */
        AnalysisRow onJava(Integer planned) {
            if (javaBlockers == 0 || !PlannedJava.satisfies(planned, requiredJava)) {
                return this;
            }
            int left = Math.max(0, blockers - javaBlockers);
            String v = "BREAKING".equals(verdict) && left == 0 ? (majors > 0 ? "REVIEW" : "COMPATIBLE") : verdict;
            return new AnalysisRow(id, pkg, from, to, status, v, requiredJava, left, majors, 0);
        }
    }

    /** The Java each repository will run on: the scenario's choice, else the decided target, else today's. */
    private Map<Long, Integer> plannedJava(List<Long> ids, Map<Long, JavaLevel> java, Constraints constraints) {
        Map<Long, Integer> out = new HashMap<>();
        jdbc.sql("SELECT id, target_java_release FROM project WHERE id = ANY (:ids::bigint[])")
                .param("ids", ids.toArray(Long[]::new))
                .query(rs -> {
                    long id = rs.getLong("id");
                    Integer target = (Integer) rs.getObject("target_java_release");
                    Integer now = java.getOrDefault(id, new JavaLevel(null, null)).release();
                    Integer planned = constraints.maxJava() != null ? constraints.maxJava()
                            : target == null ? now : now == null ? target : Integer.valueOf(Math.max(now, target));
                    if (planned != null) {
                        out.put(id, planned);
                    }
                });
        return out;
    }

    private Map<Long, List<AnalysisRow>> analyses(List<Long> projectIds) {
        Map<Long, List<AnalysisRow>> out = new HashMap<>();
        jdbc.sql("""
                        SELECT DISTINCT ON (a.project_id, a.package_id, a.from_version, a.to_version)
                               a.id, a.project_id, p.namespace, p.name, a.from_version, a.to_version, a.status, a.verdict,
                               a.required_java_release,
                               (SELECT count(*) FROM compatibility_finding f WHERE f.analysis_id = a.id AND f.severity = 'BLOCKER') AS blockers,
                               (SELECT count(*) FROM compatibility_finding f WHERE f.analysis_id = a.id AND f.severity = 'MAJOR') AS majors,
                               (SELECT count(*) FROM compatibility_finding f WHERE f.analysis_id = a.id AND f.severity = 'BLOCKER'
                                  AND f.kind = 'JDK_LEVEL_TOO_HIGH') AS java_blockers
                        FROM compatibility_analysis a JOIN software_package p ON p.id = a.package_id
                        WHERE a.project_id = ANY (:ids::bigint[])
                        ORDER BY a.project_id, a.package_id, a.from_version, a.to_version, a.requested_at DESC
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query(rs -> {
                    out.computeIfAbsent(rs.getLong("project_id"), k -> new ArrayList<>()).add(new AnalysisRow(
                            rs.getLong("id"), rs.getString("namespace") + ":" + rs.getString("name"),
                            rs.getString("from_version"), rs.getString("to_version"), rs.getString("status"),
                            rs.getString("verdict"), (Integer) rs.getObject("required_java_release"),
                            rs.getInt("blockers"), rs.getInt("majors"), rs.getInt("java_blockers")));
                });
        return out;
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

}
