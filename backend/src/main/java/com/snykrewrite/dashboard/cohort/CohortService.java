package com.snykrewrite.dashboard.cohort;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Splits the portfolio into cohorts of repositories that share the same upgrade problem, so one repository (the
 * pilot) is migrated first and the rest reuse its decisions and outcomes; then orders the cohorts.
 * <p>
 * <b>Similarity</b> of two repositories is a weighted sum of set similarities (Jaccard) and platform closeness:
 * <pre>
 *   sim = 0.40 J(open Snyk advisories) + 0.20 J(vulnerable jar@release line) + 0.30 platform + 0.10 J(Snyk Code rules)
 *   platform = 0.6 boot + 0.4 java   (boot: same minor 1, same major 0.6; java: 1 - |a-b|/9)
 * </pre>
 * Shared advisories mean the same fix removes the same vulnerabilities; the same Boot line and Java mean the same
 * migration steps, so a pilot's outcome transfers.
 * <p>
 * <b>Cohorts</b>: average-linkage agglomerative clustering (UPGMA) with a must-not-link constraint across Spring Boot
 * major lines (a Boot 2 and a Boot 3 repository never share a migration), stopped at similarity 0.42.
 * The pilot is the cohort's medoid - the member most similar to all others.
 * <p>
 * <b>Order</b>: Smith's rule (weighted shortest processing time). With value = severity-weighted vulnerabilities the
 * cohort removes and effort = pilot effort + followers' effort discounted by their similarity to the pilot, sorting by
 * value / effort descending minimises the total weighted exposure (sum over time of what is still open) - the
 * provably optimal single-team order. Waves cut that order at 50% and 80% of the reachable reduction.
 */
@Service
public class CohortService {

    private static final Logger log = LoggerFactory.getLogger(CohortService.class);
    static final double THRESHOLD = 0.42;
    private static final Duration TTL = Duration.ofMinutes(15);

    /** Everything known about one repository that similarity and effort use. */
    record Repo(long id, String slug, Integer javaNow, Integer decidedJava, String decidedBoot, String bootNow,
                Integer recJava, String recBoot, SeverityCounts open, SeverityCounts best, int breaking, int codeOpen,
                Set<Long> advisories, Set<String> jars, Set<String> rules) {

        int bootMajor() {
            return major(bootNow);
        }

        boolean jakarta() {
            return bootNow != null && recBoot != null && major(bootNow) < 3 && major(recBoot) >= 3;
        }

        /** Effort points (about one engineer-day each) to migrate this repository on its own. */
        double effort() {
            double e = 1 + 0.5 * Math.min(breaking, 20);
            if (jakarta()) {
                e += 3;
            }
            if (bootNow != null && recBoot != null) {
                e += 1.5 * Math.max(0, major(recBoot) - major(bootNow));
            }
            if (javaNow != null && recJava != null && recJava > javaNow) {
                e += 1;
            }
            return e;
        }
    }

    public record Similarity(double total, double vulnerabilities, double jars, double platform, double code) {
    }

    public record Member(long projectId, String slug, Integer javaNow, String bootNow, Integer recJava, String recBoot,
                         Integer decidedJava, String decidedBoot, int open, int fixable, int breaking, int codeOpen,
                         double effort, double similarityToPilot, boolean pilot) {
    }

    public record Cohort(int rank, int wave, String name, String bootLine, Integer java, long pilotId, String pilotSlug,
                         List<Member> members, int open, int fixable, int value, double effort, double ratio,
                         double cohesion, int sharedAdvisories, double sharedRatio, List<String> sharedJars,
                         String target, boolean jakarta, int cumulativeFixed, double cumulativeShare) {
    }

    public record Portfolio(Instant computedAt, SimilaritySettings settings, int repositories, int open, int fixable, List<Cohort> cohorts,
                            Map<String, Object> method) {
    }

    public record Similar(long projectId, String slug, Similarity similarity, String bootNow, Integer javaNow,
                          Integer decidedJava, String decidedBoot, Integer recJava, String recBoot,
                          int sharedAdvisories, List<String> reasons, boolean sameCohort) {
    }

    private final JdbcClient jdbc;
    private final UpgradeGroupService upgrades;
    private final tools.jackson.databind.json.JsonMapper json;
    private volatile SimilaritySettings settings;
    private volatile Portfolio cached;
    private volatile Map<Long, Repo> cachedRepos = Map.of();

    CohortService(JdbcClient jdbc, UpgradeGroupService upgrades, tools.jackson.databind.json.JsonMapper json) {
        this.jdbc = jdbc;
        this.upgrades = upgrades;
        this.json = json;
    }

    /** The team's similarity settings (defaults until someone changes them). */
    public SimilaritySettings settings() {
        SimilaritySettings s = settings;
        if (s == null) {
            s = jdbc.sql("SELECT value::text FROM app_setting WHERE key = 'similarity'").query(String.class).optional()
                    .map(v -> json.readValue(v, SimilaritySettings.class).normalised()).orElse(SimilaritySettings.DEFAULTS);
            settings = s;
        }
        return s;
    }

    /** Saves new settings and recomputes every cohort and similarity with them. */
    public synchronized Portfolio saveSettings(SimilaritySettings requested) {
        SimilaritySettings s = requested == null ? SimilaritySettings.DEFAULTS : requested.normalised();
        jdbc.sql("""
                INSERT INTO app_setting (key, value, updated_at) VALUES ('similarity', ?::jsonb, now())
                ON CONFLICT (key) DO UPDATE SET value = excluded.value, updated_at = now()
                """).param(json.writeValueAsString(s)).update();
        settings = s;
        return portfolio(true);
    }

    public synchronized Portfolio portfolio(boolean refresh) {
        if (!refresh && cached != null && cached.computedAt().plus(TTL).isAfter(Instant.now())) {
            return cached;
        }
        long t = System.currentTimeMillis();
        Map<Long, Repo> repos = load();
        cachedRepos = repos;
        cached = compute(repos);
        log.info("Cohorts computed for {} repositories in {} ms", repos.size(), System.currentTimeMillis() - t);
        return cached;
    }

    /** The repositories behind the current portfolio, computed on first use. */
    Map<Long, Repo> repos() {
        portfolio(false);
        return cachedRepos;
    }

    public List<Similar> similar(long projectId, int limit) {
        Portfolio p = portfolio(false);
        Map<Long, Repo> repos = cachedRepos;
        Repo me = repos.get(projectId);
        if (me == null) {
            return List.of();
        }
        Set<Long> cohort = p.cohorts().stream().filter(c -> c.members().stream().anyMatch(m -> m.projectId() == projectId))
                .flatMap(c -> c.members().stream().map(Member::projectId)).collect(Collectors.toSet());
        return repos.values().stream().filter(r -> r.id() != projectId)
                .map(r -> {
                    Similarity s = similarity(me, r, settings());
                    Set<Long> shared = new HashSet<>(me.advisories());
                    shared.retainAll(r.advisories());
                    return new Similar(r.id(), r.slug(), s, r.bootNow(), r.javaNow(), r.decidedJava(), r.decidedBoot(),
                            r.recJava(), r.recBoot(), shared.size(), reasons(me, r, s, shared.size()), cohort.contains(r.id()));
                })
                .sorted(Comparator.comparingDouble((Similar s) -> -s.similarity().total()))
                .limit(limit).toList();
    }

    // ------------------------------------------------------------------------------------------------ loading

    private Map<Long, Repo> load() {
        Map<Long, Set<Long>> advisories = sets("""
                SELECT project_id, coalesce(advisory_id, -id) FROM issue WHERE status = 'OPEN' AND issue_type = 'DEPENDENCY'
                """, rs -> rs);
        Map<Long, Set<String>> rules = sets("""
                SELECT DISTINCT project_id, rule_id FROM issue WHERE status = 'OPEN' AND issue_type = 'CODE' AND rule_id IS NOT NULL
                """, rs -> rs);
        Map<Long, Set<String>> jars = sets("""
                SELECT DISTINCT u.project_id, sp.namespace || ':' || sp.name || '@' || u.current_version
                  FROM upgrade_recommendation u JOIN software_package sp ON sp.id = u.package_id
                 WHERE u.snapshot_id = (SELECT max(snapshot_id) FROM upgrade_recommendation x WHERE x.project_id = u.project_id)
                """, rs -> rs);
        Map<Long, Integer> code = new HashMap<>();
        jdbc.sql("SELECT project_id, count(*) FROM issue WHERE status = 'OPEN' AND issue_type = 'CODE' GROUP BY 1")
                .query((rs, n) -> code.put(rs.getLong(1), rs.getInt(2))).list();
        Map<Long, Integer> breaking = new HashMap<>();
        jdbc.sql("""
                SELECT project_id, count(*) FROM (
                  SELECT DISTINCT ON (project_id, package_id) project_id, verdict FROM compatibility_analysis
                   WHERE status = 'COMPLETED' ORDER BY project_id, package_id, completed_at DESC) l
                 WHERE verdict = 'BREAKING' GROUP BY 1
                """).query((rs, n) -> breaking.put(rs.getLong(1), rs.getInt(2))).list();
        record P(long id, String slug, Integer java, Integer targetJava, String targetBoot) {
        }
        List<P> projects = jdbc.sql("SELECT id, slug, java_release, target_java_release, target_boot_version FROM project ORDER BY id")
                .query((rs, n) -> new P(rs.getLong(1), rs.getString(2), rs.getObject(3) == null ? null : rs.getInt(3),
                        rs.getObject(4) == null ? null : rs.getInt(4), rs.getString(5))).list();
        Map<Long, Repo> out = new LinkedHashMap<>();
        for (P p : projects) {
            UpgradeGroupService.Scenarios sc;
            try {
                sc = upgrades.scenarios(p.id());
            } catch (RuntimeException e) {
                log.warn("Scenarios of {} failed: {}", p.slug(), e.getMessage());
                continue;
            }
            if (sc.openNow().total() == 0 && code.getOrDefault(p.id(), 0) == 0) {
                continue;
            }
            // The recommended decision: the Java with the most fixed (lowest on ties), its best Boot.
            UpgradeGroupService.JavaChoice rec = sc.java().stream()
                    .max(Comparator.comparingInt((UpgradeGroupService.JavaChoice j) -> j.fixable().weightedScore())
                            .thenComparing(j -> -j.release())).orElse(null);
            out.put(p.id(), new Repo(p.id(), p.slug(), sc.javaNow(), p.targetJava(), p.targetBoot(), sc.bootNow(),
                    rec == null ? null : rec.release(), rec == null ? null : rec.bestBoot(), sc.openNow(), sc.bestFixable(),
                    breaking.getOrDefault(p.id(), 0), code.getOrDefault(p.id(), 0),
                    advisories.getOrDefault(p.id(), Set.of()), jars.getOrDefault(p.id(), Set.of()), rules.getOrDefault(p.id(), Set.of())));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private <T> Map<Long, Set<T>> sets(String sql, Function<Object, Object> unused) {
        Map<Long, Set<T>> out = new HashMap<>();
        jdbc.sql(sql).query((rs, n) -> out.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add((T) rs.getObject(2))).list();
        return out;
    }

    // -------------------------------------------------------------------------------------------- similarity

    static double jaccard(Set<?> a, Set<?> b) {
        if (a.isEmpty() && b.isEmpty()) {
            return 0;
        }
        Set<?> small = a.size() <= b.size() ? a : b;
        Set<?> large = small == a ? b : a;
        long inter = small.stream().filter(large::contains).count();
        return (double) inter / (a.size() + b.size() - inter);
    }

    static int major(String v) {
        if (v == null) {
            return 0;
        }
        try {
            return Integer.parseInt(v.split("[.\\-]")[0]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** group:artifact -> artifact */
    static String shortName(String coordinate) {
        return coordinate.substring(coordinate.indexOf(':') + 1);
    }

    /** jar@version -> jar@release line (a.b): versions on one line are one upgrade. */
    static Set<String> lines(Set<String> jars) {
        Set<String> out = new HashSet<>();
        for (String j : jars) {
            int at = j.lastIndexOf('@');
            out.add(at < 0 ? j : j.substring(0, at) + "@" + SimilarityDetailService.line(j.substring(at + 1)));
        }
        return out;
    }

    static String minorLine(String v) {
        if (v == null) {
            return null;
        }
        String[] p = v.split("\\.");
        return p.length >= 2 ? p[0] + "." + p[1] : v;
    }

    static Similarity similarity(Repo a, Repo b) {
        return similarity(a, b, SimilaritySettings.DEFAULTS);
    }

    static double bootScore(Repo a, Repo b, SimilaritySettings st) {
        return a.bootNow() == null && b.bootNow() == null ? 1
                : a.bootNow() == null || b.bootNow() == null ? 0
                : minorLine(a.bootNow()).equals(minorLine(b.bootNow())) ? 1
                : a.bootMajor() == b.bootMajor() ? st.bootSameMajor() : 0;
    }

    static double javaScore(Repo a, Repo b, SimilaritySettings st) {
        if (a.javaNow() == null || b.javaNow() == null) {
            return 0.5;
        }
        return switch (st.javaRule()) {
            // Java 17 is the Spring Boot 3 gate: below it only Boot 2.x is reachable without a JDK upgrade.
            case "BAND" -> (a.javaNow() >= 17) == (b.javaNow() >= 17) ? 1 : 0;
            case "EXACT" -> a.javaNow().equals(b.javaNow()) ? 1 : 0;
            default -> 1 - Math.min(1, Math.abs(a.javaNow() - b.javaNow()) / 9.0);
        };
    }

    static Similarity similarity(Repo a, Repo b, SimilaritySettings st) {
        double boot = bootScore(a, b, st);
        double platform = st.includeJava() ? st.bootShare() * boot + (1 - st.bootShare()) * javaScore(a, b, st) : boot;
        double v = jaccard(a.advisories(), b.advisories());
        double j = switch (st.jarMatch()) {
            case "EXACT" -> jaccard(a.jars(), b.jars());
            case "LIBRARY" -> jaccard(libraries(a.jars()), libraries(b.jars()));
            // Same library on the same release line counts as the same jar: 2.13.3 and 2.13.5 are one upgrade.
            default -> jaccard(lines(a.jars()), lines(b.jars()));
        };
        double c = jaccard(a.rules(), b.rules());
        return new Similarity(st.weightVulnerabilities() * v + st.weightJars() * j + st.weightPlatform() * platform + st.weightCode() * c,
                v, j, platform, c);
    }

    static Set<String> libraries(Set<String> jars) {
        Set<String> out = new HashSet<>();
        jars.forEach(j -> out.add(j.lastIndexOf('@') < 0 ? j : j.substring(0, j.lastIndexOf('@'))));
        return out;
    }

    private static List<String> reasons(Repo me, Repo r, Similarity s, int sharedAdvisories) {
        List<String> out = new ArrayList<>();
        if (me.bootNow() != null && r.bootNow() != null && minorLine(me.bootNow()).equals(minorLine(r.bootNow()))) {
            out.add("same Spring Boot line " + minorLine(r.bootNow()) + ".x");
        } else if (r.bootNow() != null) {
            out.add("Spring Boot " + r.bootNow());
        }
        if (me.javaNow() != null && me.javaNow().equals(r.javaNow())) {
            out.add("same Java " + r.javaNow());
        }
        if (sharedAdvisories > 0) {
            out.add(sharedAdvisories + " shared vulnerabilities (" + Math.round(s.vulnerabilities() * 100) + "% overlap)");
        }
        if (s.jars() > 0.2) {
            out.add(Math.round(s.jars() * 100) + "% same vulnerable jars (same release line)");
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------- cohorts

    private Portfolio compute(Map<Long, Repo> repos) {
        List<Repo> list = List.copyOf(repos.values());
        int n = list.size();
        double[][] sim = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int k = i + 1; k < n; k++) {
                sim[i][k] = sim[k][i] = similarity(list.get(i), list.get(k), settings()).total();
            }
        }
        List<List<Integer>> clusters = cluster(list, sim, settings());

        List<Cohort> cohorts = new ArrayList<>();
        for (List<Integer> c : clusters) {
            cohorts.add(cohort(list, sim, c));
        }
        // Smith's rule: highest value per unit of effort first.
        cohorts.sort(Comparator.comparingDouble((Cohort c) -> -c.ratio()).thenComparing(c -> -c.value()));
        int totalFix = cohorts.stream().mapToInt(Cohort::fixable).sum();
        int totalOpen = list.stream().mapToInt(r -> r.open().total()).sum();
        List<Cohort> ranked = new ArrayList<>();
        int cumulative = 0;
        for (int i = 0; i < cohorts.size(); i++) {
            Cohort c = cohorts.get(i);
            double before = totalFix == 0 ? 1 : (double) cumulative / totalFix;
            cumulative += c.fixable();
            double share = totalFix == 0 ? 1 : (double) cumulative / totalFix;
            int wave = before < 0.5 ? 1 : before < 0.8 ? 2 : 3;
            ranked.add(new Cohort(i + 1, wave, c.name(), c.bootLine(), c.java(), c.pilotId(), c.pilotSlug(), c.members(),
                    c.open(), c.fixable(), c.value(), c.effort(), c.ratio(), c.cohesion(), c.sharedAdvisories(), c.sharedRatio(),
                    c.sharedJars(), c.target(), c.jakarta(), cumulative, share));
        }
        Map<String, Object> method = new LinkedHashMap<>();
        method.put("similarity", settings().formula());
        method.put("clustering", "Average-linkage agglomerative clustering (UPGMA)" + (settings().separateBootMajors()
                ? ", never merging different Spring Boot major lines" : "") + ", stopped at similarity " + settings().cohortThreshold());
        method.put("pilot", "Medoid: the member most similar to the others, so its decisions and outcomes transfer best");
        method.put("effort", "Per repository: 1 + 0.5 x breaking jar changes (max 20) + 3 for javax->jakarta + 1.5 per Boot major + 1 for a Java upgrade. Followers cost less the closer they are to the pilot: x (1 - 0.6 x similarity)");
        method.put("order", "Smith's rule (weighted shortest processing time): value / effort descending, where value = severity-weighted vulnerabilities the cohort's recommended plan removes (critical 10, high 5, medium 2, low 1). Optimal for minimising total weighted exposure over time.");
        method.put("waves", "Wave 1 reaches 50% of the reachable reduction, wave 2 80%, wave 3 the rest");
        return new Portfolio(Instant.now(), settings(), n, totalOpen, totalFix, ranked, method);
    }

    /** UPGMA with must-not-link across Spring Boot majors. O(n^3) - fine for hundreds of repositories. */
    static List<List<Integer>> cluster(List<Repo> list, double[][] sim) {
        return cluster(list, sim, SimilaritySettings.DEFAULTS);
    }

    static List<List<Integer>> cluster(List<Repo> list, double[][] sim, SimilaritySettings st) {
        List<List<Integer>> clusters = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            clusters.add(new ArrayList<>(List.of(i)));
        }
        while (true) {
            double best = st.cohortThreshold();
            int bi = -1;
            int bk = -1;
            for (int i = 0; i < clusters.size(); i++) {
                for (int k = i + 1; k < clusters.size(); k++) {
                    List<Integer> a = clusters.get(i);
                    List<Integer> b = clusters.get(k);
                    if (st.separateBootMajors() && list.get(a.get(0)).bootMajor() != list.get(b.get(0)).bootMajor()) {
                        continue;
                    }
                    double s = 0;
                    for (int x : a) {
                        for (int y : b) {
                            s += sim[x][y];
                        }
                    }
                    s /= (double) a.size() * b.size();
                    if (s > best) {
                        best = s;
                        bi = i;
                        bk = k;
                    }
                }
            }
            if (bi < 0) {
                return clusters;
            }
            clusters.get(bi).addAll(clusters.remove(bk));
        }
    }

    private static Cohort cohort(List<Repo> list, double[][] sim, List<Integer> idx) {
        // Medoid as pilot; on ties the cheaper repository.
        int pilot = idx.get(0);
        double bestAvg = -1;
        for (int i : idx) {
            double avg = 0;
            for (int k : idx) {
                if (k != i) {
                    avg += sim[i][k];
                }
            }
            avg = idx.size() > 1 ? avg / (idx.size() - 1) : 1;
            if (avg > bestAvg + 1e-9 || Math.abs(avg - bestAvg) < 1e-9 && list.get(i).effort() < list.get(pilot).effort()) {
                bestAvg = avg;
                pilot = i;
            }
        }
        Repo p = list.get(pilot);
        List<Member> members = new ArrayList<>();
        double effort = p.effort();
        for (int i : idx) {
            Repo r = list.get(i);
            double s = i == pilot ? 1 : sim[i][pilot];
            if (i != pilot) {
                effort += r.effort() * (1 - 0.6 * s);
            }
            members.add(new Member(r.id(), r.slug(), r.javaNow(), r.bootNow(), r.recJava(), r.recBoot(), r.decidedJava(),
                    r.decidedBoot(), r.open().total(), r.best().total(), r.breaking(), r.codeOpen(),
                    round(r.effort()), round(s), i == pilot));
        }
        members.sort(Comparator.comparing((Member m) -> !m.pilot()).thenComparing(m -> -m.similarityToPilot()));
        int value = idx.stream().mapToInt(i -> list.get(i).best().weightedScore()).sum();
        int fixable = idx.stream().mapToInt(i -> list.get(i).best().total()).sum();
        int open = idx.stream().mapToInt(i -> list.get(i).open().total()).sum();

        // Vulnerabilities most members share: one fix, removed everywhere.
        Map<Long, Integer> advCount = new HashMap<>();
        Map<String, Integer> jarCount = new HashMap<>();
        idx.forEach(i -> {
            list.get(i).advisories().forEach(a -> advCount.merge(a, 1, Integer::sum));
            list.get(i).jars().forEach(j -> jarCount.merge(j, 1, Integer::sum));
        });
        // Shared = in at least half the members and in at least two of them.
        int half = Math.max(2, (int) Math.ceil(idx.size() / 2.0));
        int shared = (int) advCount.values().stream().filter(c -> c >= half && idx.size() > 1).count();
        double sharedRatio = advCount.isEmpty() ? 0 : (double) shared / advCount.size();
        List<String> sharedJars = idx.size() < 2 ? List.of() : jarCount.entrySet().stream().filter(e -> e.getValue() >= half)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(6).map(e -> e.getKey().substring(e.getKey().indexOf(':') + 1) + " (" + e.getValue() + ")").toList();

        String bootLine = mode(idx.stream().map(i -> minorLine(list.get(i).bootNow())).toList());
        Integer java = mode(idx.stream().map(i -> list.get(i).javaNow()).toList());
        String name = (bootLine == null ? "No Spring Boot" : "Spring Boot " + bootLine + ".x") + " · Java " + (java == null ? "?" : java);
        String target = p.recBoot() != null ? "Java " + p.recJava() + " + Spring Boot " + p.recBoot()
                : p.recJava() != null ? "Java " + p.recJava() : null;
        double cohesion = 0;
        int pairs = 0;
        for (int i : idx) {
            for (int k : idx) {
                if (i < k) {
                    cohesion += sim[i][k];
                    pairs++;
                }
            }
        }
        return new Cohort(0, 0, name, bootLine, java, p.id(), p.slug(), members, open, fixable, value, round(effort),
                round(value / Math.max(0.1, effort)), round(pairs == 0 ? 1 : cohesion / pairs), shared, round(sharedRatio),
                sharedJars, target, p.jakarta(), 0, 0);
    }

    private static <T> T mode(List<T> values) {
        return values.stream().filter(v -> v != null).collect(Collectors.groupingBy(v -> v, Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
