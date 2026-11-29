package com.snykrewrite.dashboard.cohort;

import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The math behind similarity, shown in full: a cohort's pairwise matrix, and for one pair every count and list
 * that feeds the score (shared vulnerabilities, common and distinct jars, platform, code rules), plus what the
 * full dependency inventory says.
 */
@Service
public class SimilarityDetailService {

    public record Member(long projectId, String slug, String bootNow, Integer javaNow, boolean pilot) {
    }

    public record Cell(double total, double vulnerabilities, double jars, double platform, double code) {
    }

    /** {@code matrix[i][j]} compares members i and j; the diagonal is null. */
    public record CohortMatrix(int rank, String name, List<Member> members, Cell[][] matrix, double cohesion,
                               double minimum, double maximum, List<Double> averageToOthers) {
    }

    public record Advisory(String id, String title, String severity, String library) {
    }

    /** One library both repositories have, with each one's version and how the versions compare. */
    public record JarPair(String library, String versionA, String versionB, String match) {
    }

    public record SetMath(int countA, int countB, int shared, int union, double score) {
    }

    public record Libraries(boolean available, String note, int totalA, int totalB, int sharedLibraries,
                            int sharedExactVersion, double scoreByLibrary, List<String> sharedNames,
                            List<String> onlyA, List<String> onlyB) {
    }

    public record Platform(String bootA, String bootB, double bootScore, Integer javaA, Integer javaB, double javaScore,
                           double score) {
    }

    public record Pair(Member a, Member b, double total, String formula, SimilaritySettings settings,
                       SetMath vulnerabilities, List<Advisory> sharedAdvisories, int onlyA, int onlyB,
                       SetMath jarsExact, SetMath jarsSameLine, List<JarPair> commonJars, List<String> jarsOnlyA,
                       List<String> jarsOnlyB, Libraries libraries, Platform platform,
                       SetMath codeRules, List<String> sharedRules, List<String> rulesOnlyA, List<String> rulesOnlyB) {
    }

    private final CohortService cohorts;
    private final JdbcClient jdbc;

    SimilarityDetailService(CohortService cohorts, JdbcClient jdbc) {
        this.cohorts = cohorts;
        this.jdbc = jdbc;
    }

    public CohortMatrix cohort(int rank) {
        CohortService.Cohort c = cohorts.portfolio(false).cohorts().stream().filter(x -> x.rank() == rank).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Cohort", rank));
        Map<Long, CohortService.Repo> repos = cohorts.repos();
        List<CohortService.Repo> list = c.members().stream().map(m -> repos.get(m.projectId())).filter(r -> r != null).toList();
        int n = list.size();
        Cell[][] m = new Cell[n][n];
        double sum = 0;
        double min = 1;
        double max = 0;
        int pairs = 0;
        List<Double> avg = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double rowSum = 0;
            for (int k = 0; k < n; k++) {
                if (i == k) {
                    continue;
                }
                CohortService.Similarity s = CohortService.similarity(list.get(i), list.get(k), cohorts.settings());
                m[i][k] = new Cell(r(s.total()), r(s.vulnerabilities()), r(s.jars()), r(s.platform()), r(s.code()));
                rowSum += s.total();
                if (i < k) {
                    sum += s.total();
                    min = Math.min(min, s.total());
                    max = Math.max(max, s.total());
                    pairs++;
                }
            }
            avg.add(r(n > 1 ? rowSum / (n - 1) : 1));
        }
        List<Member> members = list.stream().map(x -> new Member(x.id(), x.slug(), x.bootNow(), x.javaNow(), x.id() == c.pilotId())).toList();
        return new CohortMatrix(rank, c.name(), members, m, r(pairs == 0 ? 1 : sum / pairs), r(pairs == 0 ? 1 : min), r(pairs == 0 ? 1 : max), avg);
    }

    public Pair pair(long idA, long idB) {
        Map<Long, CohortService.Repo> repos = cohorts.repos();
        CohortService.Repo a = repos.get(idA);
        CohortService.Repo b = repos.get(idB);
        if (a == null || b == null) {
            throw new ResourceNotFoundException("Repository", a == null ? idA : idB);
        }
        SimilaritySettings st = cohorts.settings();
        CohortService.Similarity s = CohortService.similarity(a, b, st);

        // Vulnerabilities (Snyk advisories)
        Set<Long> shared = new HashSet<>(a.advisories());
        shared.retainAll(b.advisories());
        SetMath vulns = math(a.advisories().size(), b.advisories().size(), shared.size());
        List<Advisory> sharedList = shared.isEmpty() ? List.of() : jdbc.sql("""
                        SELECT DISTINCT ON (ad.id) ad.external_id, ad.title, ad.severity, sp.name
                          FROM advisory ad JOIN issue i ON i.advisory_id = ad.id JOIN software_package sp ON sp.id = i.package_id
                         WHERE ad.id = ANY(?) AND i.project_id = ?
                        """).params(shared.toArray(Long[]::new), idA)
                .query((rs, n) -> new Advisory(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))).list()
                .stream().sorted(Comparator.comparingInt((Advisory x) -> List.of("CRITICAL", "HIGH", "MEDIUM", "LOW").indexOf(x.severity()))
                        .thenComparing(Advisory::library)).toList();

        // Vulnerable jars: exact version, same release line, different line
        Map<String, Set<String>> va = byLibrary(a.jars());
        Map<String, Set<String>> vb = byLibrary(b.jars());
        List<JarPair> common = new ArrayList<>();
        int exact = 0;
        int sameLine = 0;
        for (String lib : new TreeSet<>(va.keySet())) {
            if (!vb.containsKey(lib)) {
                continue;
            }
            String x = String.join(", ", va.get(lib));
            String y = String.join(", ", vb.get(lib));
            boolean isExact = va.get(lib).stream().anyMatch(vb.get(lib)::contains);
            boolean isLine = va.get(lib).stream().anyMatch(p -> vb.get(lib).stream().anyMatch(q -> line(p).equals(line(q))));
            String match = isExact ? "exact" : isLine ? "same line" : "different line";
            exact += isExact ? 1 : 0;
            sameLine += isLine ? 1 : 0;
            common.add(new JarPair(lib, x, y, match));
        }
        common.sort(Comparator.comparingInt((JarPair j) -> List.of("exact", "same line", "different line").indexOf(j.match())).thenComparing(JarPair::library));
        List<String> jarsOnlyA = va.keySet().stream().filter(l -> !vb.containsKey(l)).sorted().map(l -> l + " " + String.join(", ", va.get(l))).toList();
        List<String> jarsOnlyB = vb.keySet().stream().filter(l -> !va.containsKey(l)).sorted().map(l -> l + " " + String.join(", ", vb.get(l))).toList();
        SetMath jarsExact = math(a.jars().size(), b.jars().size(), (int) a.jars().stream().filter(b.jars()::contains).count());
        Set<String> lineA = new HashSet<>();
        Set<String> lineB = new HashSet<>();
        a.jars().forEach(j -> lineA.add(libOf(j) + "@" + line(verOf(j))));
        b.jars().forEach(j -> lineB.add(libOf(j) + "@" + line(verOf(j))));
        SetMath jarsLine = math(lineA.size(), lineB.size(), (int) lineA.stream().filter(lineB::contains).count());

        // Code rules
        Set<String> rs = new TreeSet<>(a.rules());
        rs.retainAll(b.rules());
        SetMath code = math(a.rules().size(), b.rules().size(), rs.size());

        double bootScore = CohortService.bootScore(a, b, st);
        double javaScore = st.includeJava() ? CohortService.javaScore(a, b, st) : 0;
        Platform platform = new Platform(a.bootNow(), b.bootNow(), bootScore, a.javaNow(), b.javaNow(), r(javaScore), r(s.platform()));

        String formula = String.format("%.2f × %.3f (vulnerabilities) + %.2f × %.3f (jars) + %.2f × %.3f (platform) + %.2f × %.3f (code rules) = %.3f",
                st.weightVulnerabilities(), s.vulnerabilities(), st.weightJars(), s.jars(), st.weightPlatform(), s.platform(),
                st.weightCode(), s.code(), s.total());
        return new Pair(member(a), member(b), r(s.total()), formula, st, vulns, sharedList,
                a.advisories().size() - shared.size(), b.advisories().size() - shared.size(),
                jarsExact, jarsLine, common, jarsOnlyA, jarsOnlyB, libraries(idA, idB), platform,
                code, List.copyOf(rs), a.rules().stream().filter(x -> !b.rules().contains(x)).sorted().toList(),
                b.rules().stream().filter(x -> !a.rules().contains(x)).sorted().toList());
    }

    /** Every library each repository uses (not only vulnerable ones), from the dependency inventory. */
    private Libraries libraries(long a, long b) {
        Map<Long, Map<String, Set<String>>> libs = new HashMap<>();
        jdbc.sql("""
                        SELECT d.project_id, d.coordinate, d.version FROM repo_dependency d
                          JOIN repo_inventory i ON i.project_id = d.project_id AND i.status = 'DONE'
                         WHERE d.project_id IN (?, ?) AND coalesce(d.scope, '') <> 'test'
                        """).params(a, b)
                .query((rs, n) -> libs.computeIfAbsent(rs.getLong(1), k -> new TreeMap<>())
                        .computeIfAbsent(rs.getString(2), k -> new TreeSet<>()).add(rs.getString(3))).list();
        Map<String, Set<String>> la = libs.get(a);
        Map<String, Set<String>> lb = libs.get(b);
        if (la == null || lb == null) {
            return new Libraries(false, "The dependency inventory has not resolved " + (la == null && lb == null ? "either repository" : la == null ? "the first repository" : "the second repository") + " yet.",
                    la == null ? 0 : la.size(), lb == null ? 0 : lb.size(), 0, 0, 0, List.of(), List.of(), List.of());
        }
        List<String> sharedNames = la.keySet().stream().filter(lb::containsKey).toList();
        int sameVersion = (int) sharedNames.stream().filter(l -> la.get(l).stream().anyMatch(lb.get(l)::contains)).count();
        int union = la.size() + lb.size() - sharedNames.size();
        return new Libraries(true, "Runtime and compile dependencies from mvn dependency:tree (test-only jars left out).",
                la.size(), lb.size(), sharedNames.size(), sameVersion, r(union == 0 ? 0 : (double) sharedNames.size() / union),
                sharedNames.stream().map(CohortService::shortName).toList(),
                la.keySet().stream().filter(l -> !lb.containsKey(l)).map(CohortService::shortName).toList(),
                lb.keySet().stream().filter(l -> !la.containsKey(l)).map(CohortService::shortName).toList());
    }

    private static Member member(CohortService.Repo r) {
        return new Member(r.id(), r.slug(), r.bootNow(), r.javaNow(), false);
    }

    private static Map<String, Set<String>> byLibrary(Set<String> jars) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        jars.forEach(j -> out.computeIfAbsent(CohortService.shortName(libOf(j)), k -> new TreeSet<>()).add(verOf(j)));
        return out;
    }

    private static String libOf(String jar) {
        return jar.substring(0, jar.lastIndexOf('@'));
    }

    private static String verOf(String jar) {
        return jar.substring(jar.lastIndexOf('@') + 1);
    }

    /** Release line a.b of a version: 2.13.3 -> 2.13. */
    static String line(String version) {
        String[] p = version.split("[.-]");
        return p.length >= 2 ? p[0] + "." + p[1] : version;
    }

    private static SetMath math(int a, int b, int shared) {
        int union = a + b - shared;
        return new SetMath(a, b, shared, union, r(union == 0 ? 0 : (double) shared / union));
    }

    private static double r(double v) {
        return Math.round(v * 1000) / 1000.0;
    }
}
