package com.snykrewrite.dashboard.inventory;

import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformBom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where a jar version runs in the portfolio, and whether each repository FORCES it: runs a version other than the one
 * its Spring Boot release (or the jar that brings it in) would give it. A forced version is what a planner patch or
 * pin creates, so "another repository already forces this version on the same Spring" is the evidence that matters -
 * no Spring release ships it.
 */
@Service
public class JarSearchService {

    /** How a repository gets the jar. */
    public enum How { FORCED, MANAGED, FROM_PARENT, DIRECT }

    /** EXACT = same a.b.c, LINE = same a.b (last number differs), OTHER = another line. */
    public enum Match { EXACT, LINE, OTHER }

    public record Framework(String name, String version) {
    }

    public record RepoSpring(String bootVersion, String springVersion, List<Framework> frameworks) {
        /** Spring Boot when the repository uses it, else Spring Framework. */
        String reference() {
            return bootVersion != null ? bootVersion : springVersion;
        }

        String referenceName() {
            return bootVersion != null ? "Spring Boot" : springVersion != null ? "Spring Framework" : null;
        }
    }

    public record Hit(long projectId, String slug, String coordinate, String version, How how, String expected, String expectedFrom,
                      String parent, String parentVersion, String bootVersion, String springVersion, List<Framework> frameworks,
                      Match match) {
    }

    public record ForcedMatch(long projectId, String slug, String version, Match jarMatch, String springName, String springVersion,
                              Match springMatch, String expected, String parent, String parentVersion) {
    }

    /** For one jar version this repository forces: the other repositories that force it too, on the same Spring. */
    public record ForcedElsewhere(String packageName, String toVersion, String springName, String springVersion,
                                  List<ForcedMatch> matches, int exact, int sameLine) {
    }

    public record JarRef(String packageName, String toVersion) {
    }

    /** What counts as a framework - libraries such as Netty, Jackson, Tomcat or Logback do not. */
    private static final Map<String, String> FRAMEWORKS = new LinkedHashMap<>();

    static {
        FRAMEWORKS.put("org.springframework.boot:spring-boot", "Spring Boot");
        FRAMEWORKS.put("org.springframework:spring-core", "Spring Framework");
        FRAMEWORKS.put("org.springframework.cloud:spring-cloud-commons", "Spring Cloud");
        FRAMEWORKS.put("org.springframework.security:spring-security-core", "Spring Security");
        FRAMEWORKS.put("org.springframework.data:spring-data-commons", "Spring Data");
        FRAMEWORKS.put("org.hibernate.orm:hibernate-core", "Hibernate");
        FRAMEWORKS.put("org.hibernate:hibernate-core", "Hibernate");
        FRAMEWORKS.put("org.mybatis:mybatis", "MyBatis");
        FRAMEWORKS.put("com.baomidou:mybatis-plus-core", "MyBatis-Plus");
        FRAMEWORKS.put("org.apache.dubbo:dubbo", "Dubbo");
        FRAMEWORKS.put("com.alibaba:dubbo", "Dubbo");
        FRAMEWORKS.put("org.apache.struts:struts2-core", "Struts");
        FRAMEWORKS.put("io.quarkus:quarkus-core", "Quarkus");
        FRAMEWORKS.put("io.micronaut:micronaut-core", "Micronaut");
        FRAMEWORKS.put("com.alibaba.cloud:spring-cloud-alibaba-commons", "Spring Cloud Alibaba");
    }

    private static final Duration TTL = Duration.ofMinutes(10);

    private final JdbcClient jdbc;
    private final PlatformBom boot;
    private final EffectivePomResolver poms;
    private final Map<String, Map<String, String>> declaredByParent = new ConcurrentHashMap<>();
    private volatile Map<Long, RepoSpring> springs = Map.of();
    private volatile Instant springsAt = Instant.EPOCH;

    JarSearchService(JdbcClient jdbc, PlatformBom boot, EffectivePomResolver poms) {
        this.jdbc = jdbc;
        this.boot = boot;
        this.poms = poms;
    }

    // ------------------------------------------------------------------------------------------- repositories

    /** Every resolved repository's Spring Boot, Spring Framework and frameworks, from its dependency tree. */
    public Map<Long, RepoSpring> springs() {
        if (springsAt.plus(TTL).isAfter(Instant.now())) {
            return springs;
        }
        Map<Long, Map<String, String>> found = new HashMap<>();
        jdbc.sql("SELECT project_id, coordinate, version FROM repo_dependency WHERE coordinate = ANY(?)")
                .param(FRAMEWORKS.keySet().toArray(String[]::new))
                .query((rs, n) -> found.computeIfAbsent(rs.getLong(1), k -> new LinkedHashMap<>())
                        .merge(FRAMEWORKS.get(rs.getString(2)), rs.getString(3), JarSearchService::newer)).list();
        Map<Long, RepoSpring> out = new HashMap<>();
        found.forEach((id, fw) -> {
            List<Framework> list = new ArrayList<>();
            fw.forEach((name, v) -> list.add(new Framework(name, v)));
            out.put(id, new RepoSpring(fw.get("Spring Boot"), fw.get("Spring Framework"), list));
        });
        springs = out;
        springsAt = Instant.now();
        return out;
    }

    private static String newer(String a, String b) {
        return ArtifactVersion.of(b).isNewerThan(ArtifactVersion.of(a)) ? b : a;
    }

    // ----------------------------------------------------------------------------------------------- forced?

    private record Row(long projectId, String slug, String coordinate, String version, int depth, String parent, String parentVersion) {
    }

    /** How the repository gets this jar: forced (differs from what Spring Boot / its parent gives), managed, from its parent, declared. */
    private Hit classify(Row r, RepoSpring spring, Match match) {
        String bootVersion = spring == null ? null : spring.bootVersion();
        String springVersion = spring == null ? null : spring.springVersion();
        List<Framework> fw = spring == null ? List.of() : spring.frameworks();
        if (bootVersion != null) {
            String managed = boot.managedVersions(bootVersion).get(r.coordinate());
            if (managed != null) {
                How how = managed.equals(r.version()) ? How.MANAGED : How.FORCED;
                return new Hit(r.projectId(), r.slug(), r.coordinate(), r.version(), how, managed, "Spring Boot " + bootVersion,
                        r.parent(), r.parentVersion(), bootVersion, springVersion, fw, match);
            }
        }
        if (r.parent() != null && r.parentVersion() != null) {
            String declared = declaredBy(r.parent(), r.parentVersion()).get(r.coordinate());
            if (declared != null && !declared.contains("$") && !declared.startsWith("[")) {
                How how = declared.equals(r.version()) ? How.FROM_PARENT : How.FORCED;
                return new Hit(r.projectId(), r.slug(), r.coordinate(), r.version(), how, declared,
                        r.parent().substring(r.parent().indexOf(':') + 1) + " " + r.parentVersion(),
                        r.parent(), r.parentVersion(), bootVersion, springVersion, fw, match);
            }
            return new Hit(r.projectId(), r.slug(), r.coordinate(), r.version(), How.FROM_PARENT, null, null,
                    r.parent(), r.parentVersion(), bootVersion, springVersion, fw, match);
        }
        return new Hit(r.projectId(), r.slug(), r.coordinate(), r.version(), How.DIRECT, null, null, null, null,
                bootVersion, springVersion, fw, match);
    }

    /** The versions a jar's own POM declares for its dependencies (resolved properties), memoised - releases never change. */
    private Map<String, String> declaredBy(String parent, String version) {
        return declaredByParent.computeIfAbsent(parent + "@" + version, k -> {
            try {
                Map<String, String> m = new HashMap<>();
                poms.runtimeDependencies(PackageCoordinate.parse(parent, PackageCoordinate.MAVEN), version)
                        .forEach(d -> m.put(d.pkg().namespace() + ":" + d.pkg().name(), d.version()));
                return m;
            } catch (RuntimeException e) {
                return Map.of();
            }
        });
    }

    static Match match(String version, String wanted) {
        if (wanted == null || wanted.isBlank() || version == null) {
            return Match.OTHER;
        }
        if (strip(version).equals(strip(wanted))) {
            return Match.EXACT;
        }
        return line(version).equals(line(wanted)) ? Match.LINE : Match.OTHER;
    }

    /** "5.2.20.RELEASE" and "5.2.20" are one release; "4.1.118.Final" and "4.1.118" too. */
    private static String strip(String v) {
        return v.replaceAll("(?i)[.-](RELEASE|Final|GA)$", "");
    }

    static String line(String v) {
        String[] p = strip(v).split("[.-]");
        return p.length >= 2 ? p[0] + "." + p[1] : v;
    }

    /** The jar's rows: one per repository and version (the shallowest occurrence says what brings it in). */
    private List<Row> rows(String coordinate) {
        return jdbc.sql("""
                        SELECT DISTINCT ON (d.project_id, d.version) d.project_id, p.slug, d.coordinate, d.version, d.depth, d.parent, d.parent_version
                          FROM repo_dependency d JOIN project p ON p.id = d.project_id
                         WHERE d.coordinate = ? AND coalesce(d.scope, '') <> 'test'
                         ORDER BY d.project_id, d.version, d.depth
                        """).param(coordinate)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5),
                        rs.getString(6), rs.getString(7))).list();
    }

    // ----------------------------------------------------------------------------------------------- answers

    /**
     * Each jar version this repository forces: other repositories forcing the same jar version (exact, else same a.b line)
     * on the same Spring (Spring Boot if this repository uses it, else Spring Framework; exact, else same a.b line).
     *
     * @param springBoot the Spring Boot version this repository ends up on (the plan's), or null to use its own
     */
    public List<ForcedElsewhere> forcedElsewhere(long projectId, String springBoot, List<JarRef> jars) {
        Map<Long, RepoSpring> all = springs();
        RepoSpring mine = all.get(projectId);
        String name = springBoot != null ? "Spring Boot" : mine == null ? null : mine.referenceName();
        String reference = springBoot != null ? springBoot : mine == null ? null : mine.reference();
        List<ForcedElsewhere> out = new ArrayList<>();
        for (JarRef j : jars) {
            List<ForcedMatch> matches = new ArrayList<>();
            if (reference != null) {
                for (Row r : rows(j.packageName())) {
                    if (r.projectId() == projectId) {
                        continue;
                    }
                    Match jarMatch = match(r.version(), j.toVersion());
                    if (jarMatch == Match.OTHER) {
                        continue;
                    }
                    RepoSpring theirs = all.get(r.projectId());
                    String theirVersion = theirs == null ? null : "Spring Boot".equals(name) ? theirs.bootVersion() : theirs.springVersion();
                    Match springMatch = match(theirVersion, reference);
                    if (springMatch == Match.OTHER) {
                        continue;
                    }
                    Hit h = classify(r, theirs, jarMatch);
                    if (h.how() != How.FORCED) {
                        continue;
                    }
                    matches.add(new ForcedMatch(r.projectId(), r.slug(), r.version(), jarMatch, name, theirVersion, springMatch,
                            h.expected(), r.parent(), r.parentVersion()));
                }
            }
            // One entry per repository: its closest version (exact before same line, then the newest).
            Map<Long, ForcedMatch> best = new LinkedHashMap<>();
            Comparator<ForcedMatch> closer = Comparator.comparingInt((ForcedMatch m) -> m.jarMatch().ordinal() + m.springMatch().ordinal())
                    .thenComparing((ForcedMatch m) -> ArtifactVersion.of(m.version()), Comparator.reverseOrder());
            matches.forEach(m -> best.merge(m.projectId(), m, (a, b) -> closer.compare(a, b) <= 0 ? a : b));
            matches = new ArrayList<>(best.values());
            matches.sort(closer.thenComparing(ForcedMatch::slug));
            int exact = (int) matches.stream().filter(m -> m.jarMatch() == Match.EXACT && m.springMatch() == Match.EXACT).count();
            out.add(new ForcedElsewhere(j.packageName(), j.toVersion(), name, reference, matches, exact, matches.size() - exact));
        }
        return out;
    }

    /** Every repository running the jar (optionally a version: exact or same line), how it gets there, and its frameworks. */
    public List<Hit> search(String coordinate, String version, boolean forcedOnly) {
        Map<Long, RepoSpring> all = springs();
        List<Hit> out = new ArrayList<>();
        for (Row r : rows(coordinate)) {
            Match m = version == null || version.isBlank() ? Match.EXACT : match(r.version(), version);
            if (m == Match.OTHER) {
                continue; // another release line than the one asked for
            }
            Hit h = classify(r, all.get(r.projectId()), m);
            if (!forcedOnly || h.how() == How.FORCED) {
                out.add(h);
            }
        }
        out.sort(Comparator.comparingInt((Hit h) -> h.match().ordinal()).thenComparing(Hit::slug));
        return out;
    }

    /** Jar names matching what was typed, most used first. */
    public List<Map<String, Object>> suggest(String q) {
        String like = "%" + q.trim().toLowerCase().replace("%", "") + "%";
        return jdbc.sql("""
                        SELECT coordinate, count(DISTINCT project_id) repos, count(DISTINCT version) versions
                          FROM repo_dependency WHERE lower(coordinate) LIKE ? GROUP BY coordinate
                         ORDER BY (lower(split_part(coordinate, ':', 2)) = ?) DESC, repos DESC LIMIT 15
                        """).params(like, q.trim().toLowerCase())
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("coordinate", rs.getString(1));
                    m.put("repositories", rs.getInt(2));
                    m.put("versions", rs.getInt(3));
                    return m;
                }).list();
    }

    /** The versions of one jar in the portfolio, with how many repositories run each. */
    public List<Map<String, Object>> versions(String coordinate) {
        // In use (resolved dependency tree) plus Snyk's recommended upgrade targets from each repository's latest scan,
        // so a version nobody runs yet but Snyk recommends is listed too.
        return jdbc.sql("""
                        WITH used AS (
                            SELECT version, count(DISTINCT project_id) repos FROM repo_dependency
                             WHERE coordinate = :c AND coalesce(scope, '') <> 'test' GROUP BY version),
                        latest AS (SELECT project_id, max(id) id FROM scan_snapshot GROUP BY project_id),
                        rec AS (
                            SELECT r.target_version version, count(DISTINCT r.project_id) repos
                              FROM upgrade_recommendation r
                              JOIN latest l ON l.id = r.snapshot_id
                              JOIN software_package p ON p.id = r.package_id
                             WHERE p.namespace || ':' || p.name = :c AND r.target_version IS NOT NULL AND r.target_version <> ''
                               -- for a transitive jar the target is a version of the direct jar that brings it in, not of this jar
                               AND coalesce(nullif(split_part(r.introduced_through, '@', 1), ''), :c) = :c
                             GROUP BY r.target_version)
                        SELECT coalesce(u.version, r.version), coalesce(u.repos, 0), coalesce(r.repos, 0)
                          FROM used u FULL JOIN rec r ON r.version = u.version
                        """).param("c", coordinate)
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("version", rs.getString(1));
                    m.put("repositories", rs.getInt(2));
                    m.put("recommendedFor", rs.getInt(3));
                    return m;
                }).list().stream()
                .sorted(Comparator.comparing((Map<String, Object> m) -> ArtifactVersion.of((String) m.get("version"))).reversed())
                .toList();
    }

    Optional<RepoSpring> springOf(long projectId) {
        return Optional.ofNullable(springs().get(projectId));
    }
}
