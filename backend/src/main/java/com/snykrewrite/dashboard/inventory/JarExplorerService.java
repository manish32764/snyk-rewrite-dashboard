package com.snykrewrite.dashboard.inventory;

import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The jar explorer: every jar in the portfolio with its Snyk vulnerabilities, the dependency tree around a jar version
 * (what brings it in, what it brings in) and side-by-side comparison of versions including what they bring in.
 *
 * <p>Vulnerability counts come first from the uploaded Snyk reports (open issues in each repository's latest scan, the
 * jar version Snyk saw). A jar version a scanned repository runs without any open issue counts as clean. Otherwise the
 * counts stored from Snyk's public database (security.snyk.io, fetched on request) are used, else the version is unknown.
 *
 * <p>For a transitive jar, Snyk recommends upgrading the <em>direct</em> dependency that brings it in
 * ("spring-context-support 6.2.19 -> 7.0.11" fixes spring-beans), so recommendations carry that "via" jar.
 */
@Service
public class JarExplorerService {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final int MAX_DEPTH = 8;
    private static final int MAX_NODES = 2500;
    private static final int MAX_PARENT_NODES = 400;
    private static final int MAX_PARENTS_PER_LEVEL = 30;

    public enum Source { REPORT, CLEAN, SNYK_DB, UNKNOWN }

    /** Vulnerability counts by severity, and where they come from. */
    public record Vulns(Source source, int critical, int high, int medium, int low, int total) {
        static final Vulns UNKNOWN = new Vulns(Source.UNKNOWN, 0, 0, 0, 0, 0);

        static Vulns of(Source source, Collection<String> severities) {
            int c = 0, h = 0, m = 0, l = 0;
            for (String s : severities) {
                switch (s) {
                    case "CRITICAL" -> c++;
                    case "HIGH" -> h++;
                    case "MEDIUM" -> m++;
                    default -> l++;
                }
            }
            return new Vulns(source, c, h, m, l, c + h + m + l);
        }

        boolean vulnerable() {
            return total > 0;
        }

        static final Vulns NONE = new Vulns(Source.REPORT, 0, 0, 0, 0, 0);

        Vulns plus(Vulns o) {
            Source s = source == Source.UNKNOWN && o.total == 0 ? Source.UNKNOWN : Source.REPORT;
            return new Vulns(s, critical + o.critical, high + o.high, medium + o.medium, low + o.low, total + o.total);
        }

        static Vulns sum(Collection<Vulns> all) {
            Vulns out = NONE;
            for (Vulns v : all) {
                out = out.plus(v);
            }
            return out;
        }
    }

    public record Advisory(String id, String severity, String title) {
    }

    /** "Upgrade {via} to {toVersion}" - for a direct jar via is the jar itself. */
    public record Recommendation(String via, String toVersion, int repositories) {
    }

    public record VulnerableVersion(String version, Vulns vulns, int repositories) {
    }

    /** Absent vulns / brings: none reported. Empty lists are left out to keep the catalog small. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record CatalogEntry(String coordinate, String family, int repositories, int directRepositories, int versions,
                               Vulns vulns, int vulnerableRepositories, List<VulnerableVersion> vulnerableVersions,
                               List<Recommendation> recommended, Vulns brings, int bringsJars) {
    }

    public record TreeNode(String coordinate, String version, int repositories, int directRepositories, Vulns vulns,
                           int vulnerableBelow, int vulnsBelow, Vulns below, Vulns rollup, boolean cycle, boolean truncated,
                           List<TreeNode> children) {
    }

    public record ParentNode(String coordinate, String version, int repositories, int directRepositories, Vulns vulns,
                             boolean truncated, List<ParentNode> parents) {
    }

    /** "PORTFOLIO": the tree as repositories resolve it; "POM": no repository runs this version, read from its POM. */
    public record Tree(String coordinate, String version, String source, int repositories, int directRepositories,
                       Vulns vulns, List<Advisory> advisories, List<Recommendation> recommended,
                       List<TreeNode> children, List<ParentNode> broughtBy, Vulns below, int vulnerableBelow, Vulns rollup) {
    }

    public record Dep(String coordinate, String version, int depth, String via, Vulns vulns) {
    }

    public record CompareColumn(String version, String source, int repositories, int recommendedFor, Vulns own,
                                List<Advisory> advisories, List<Dep> transitive, Vulns transitiveTotal,
                                int vulnerableTransitive, int unknownTransitive) {
    }

    // ------------------------------------------------------------------------------------------- the model

    private record Edge(String parentKey, String childKey) {
    }

    private record Rec(String coordinate, String via, String toVersion, long projectId) {
    }

    private record Model(Map<String, Map<String, Set<Long>>> children, Map<String, Map<String, Set<Long>>> parents,
                         Map<String, Set<Long>> usedIn, Map<String, Set<Long>> directIn, Map<String, Set<String>> versionsOf,
                         Map<String, Map<String, String>> advisories, Map<String, Set<Long>> vulnIn,
                         Map<String, Advisory> advisoryInfo, Set<Long> scanned, List<Rec> recs,
                         Map<String, Map<String, String>> broughtVulns, Instant at) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final EffectivePomResolver poms;
    private final Map<String, List<String[]>> pomChildren = new ConcurrentHashMap<>();
    private volatile Model model;

    JarExplorerService(JdbcClient jdbc, JsonMapper json, EffectivePomResolver poms) {
        this.jdbc = jdbc;
        this.json = json;
        this.poms = poms;
    }

    static String key(String coordinate, String version) {
        return coordinate + "@" + version;
    }

    static String coordOf(String key) {
        return key.substring(0, key.lastIndexOf('@'));
    }

    static String versionOf(String key) {
        return key.substring(key.lastIndexOf('@') + 1);
    }

    private Model model() {
        Model m = model;
        if (m != null && m.at().plus(TTL).isAfter(Instant.now())) {
            return m;
        }
        synchronized (this) {
            if (model != null && model.at().plus(TTL).isAfter(Instant.now())) {
                return model;
            }
            model = load();
            return model;
        }
    }

    /** Forgets the cached model (after new reports or a new inventory). */
    public void invalidate() {
        model = null;
    }

    private Model load() {
        Map<String, Map<String, Set<Long>>> children = new HashMap<>();
        Map<String, Map<String, Set<Long>>> parents = new HashMap<>();
        Map<String, Set<Long>> usedIn = new HashMap<>();
        Map<String, Set<Long>> directIn = new HashMap<>();
        Map<String, Set<String>> versionsOf = new HashMap<>();
        jdbc.sql("""
                        SELECT project_id, coordinate, version, depth, parent, parent_version FROM repo_dependency
                         WHERE coalesce(scope, '') <> 'test'
                        """)
                .query(rs -> {
                    long p = rs.getLong(1);
                    String k = key(rs.getString(2), rs.getString(3));
                    usedIn.computeIfAbsent(k, x -> new HashSet<>()).add(p);
                    versionsOf.computeIfAbsent(rs.getString(2), x -> new HashSet<>()).add(rs.getString(3));
                    if (rs.getInt(4) <= 1 || rs.getString(5) == null) {
                        directIn.computeIfAbsent(k, x -> new HashSet<>()).add(p);
                    } else {
                        String pk = key(rs.getString(5), rs.getString(6));
                        children.computeIfAbsent(pk, x -> new HashMap<>()).computeIfAbsent(k, x -> new HashSet<>()).add(p);
                        parents.computeIfAbsent(k, x -> new HashMap<>()).computeIfAbsent(pk, x -> new HashSet<>()).add(p);
                    }
                });

        Map<String, Map<String, String>> advisories = new HashMap<>();
        Map<String, Set<Long>> vulnIn = new HashMap<>();
        Map<String, Advisory> info = new HashMap<>();
        List<Rec> recs = new ArrayList<>();
        Set<String> seenRec = new HashSet<>();
        Map<String, Map<String, String>> brought = new HashMap<>();
        jdbc.sql("""
                        SELECT i.project_id, p.namespace || ':' || p.name, o.installed_version,
                               coalesce(a.external_id, i.title), i.severity, coalesce(a.title, i.title),
                               o.introduced_through, o.recommended_version
                          FROM issue i
                          JOIN software_package p ON p.id = i.package_id
                          JOIN issue_observation o ON o.issue_id = i.id AND o.snapshot_id = i.last_seen_snapshot_id
                          LEFT JOIN advisory a ON a.id = i.advisory_id
                         WHERE i.status = 'OPEN' AND i.issue_type = 'DEPENDENCY' AND o.installed_version IS NOT NULL
                        """)
                .query(rs -> {
                    long project = rs.getLong(1);
                    String coordinate = rs.getString(2);
                    String k = key(coordinate, rs.getString(3));
                    String id = rs.getString(4);
                    String severity = rs.getString(5);
                    advisories.computeIfAbsent(k, x -> new HashMap<>()).put(id, severity);
                    vulnIn.computeIfAbsent(k, x -> new HashSet<>()).add(project);
                    info.putIfAbsent(id, new Advisory(id, severity, rs.getString(6)));
                    String through = rs.getString(7);
                    String via = through == null ? coordinate : through.contains("@") ? through.substring(0, through.lastIndexOf('@')) : through;
                    if (!via.equals(coordinate)) {
                        brought.computeIfAbsent(via, x -> new HashMap<>()).put(coordinate + "#" + id, severity);
                    }
                    String to = rs.getString(8);
                    if (to != null && !to.isBlank() && seenRec.add(coordinate + "|" + via + "|" + to + "|" + project)) {
                        recs.add(new Rec(coordinate, via, to, project));
                    }
                });

        Set<Long> scanned = new HashSet<>(jdbc.sql("SELECT DISTINCT project_id FROM scan_snapshot WHERE covers_dependencies")
                .query(Long.class).list());
        return new Model(children, parents, usedIn, directIn, versionsOf, advisories, vulnIn, info, scanned, recs, brought, Instant.now());
    }

    // ------------------------------------------------------------------------------------------- vulnerabilities

    /** Snyk's public database, as stored: key -> severities (only status OK). */
    private Map<String, List<String>> storedDb(Collection<String> keys) {
        Map<String, List<String>> out = new HashMap<>();
        storedDbVulns(keys).forEach((k, list) -> out.put(k, list.stream().map(SnykVersionVulnsService.Vuln::severity).toList()));
        return out;
    }

    /** Snyk's public database, as stored: key -> advisories (only status OK). */
    private Map<String, List<SnykVersionVulnsService.Vuln>> storedDbVulns(Collection<String> keys) {
        if (keys.isEmpty()) {
            return Map.of();
        }
        Map<String, List<SnykVersionVulnsService.Vuln>> out = new HashMap<>();
        jdbc.sql("SELECT coordinate || '@' || version, vulns::text FROM snyk_version_vulns WHERE status = 'OK' AND coordinate || '@' || version = ANY(?)")
                .param(keys.toArray(String[]::new))
                .query(rs -> {
                    out.put(rs.getString(1), List.of(json.readValue(rs.getString(2), SnykVersionVulnsService.Vuln[].class)));
                });
        return out;
    }

    private Vulns vulnsOf(Model m, String key, Map<String, List<String>> db) {
        Map<String, String> adv = m.advisories().get(key);
        if (adv != null) {
            return Vulns.of(Source.REPORT, adv.values());
        }
        Set<Long> used = m.usedIn().get(key);
        if (used != null && used.stream().anyMatch(m.scanned()::contains)) {
            return new Vulns(Source.CLEAN, 0, 0, 0, 0, 0);
        }
        List<String> stored = db.get(key);
        return stored != null ? Vulns.of(Source.SNYK_DB, stored) : Vulns.UNKNOWN;
    }

    private static int size(Map<String, Set<Long>> map, String key) {
        Set<Long> s = map.get(key);
        return s == null ? 0 : s.size();
    }

    // ------------------------------------------------------------------------------------------- catalog

    /** Every jar the portfolio runs or Snyk reports, with its vulnerabilities and Snyk's recommendations. */
    public List<CatalogEntry> catalog() {
        Model m = model();
        Map<String, Set<Long>> repos = new HashMap<>();
        Map<String, Set<Long>> direct = new HashMap<>();
        m.usedIn().forEach((k, p) -> repos.computeIfAbsent(coordOf(k), x -> new HashSet<>()).addAll(p));
        m.directIn().forEach((k, p) -> direct.computeIfAbsent(coordOf(k), x -> new HashSet<>()).addAll(p));
        Map<String, Map<String, String>> advByCoord = new HashMap<>();
        Map<String, Set<Long>> vulnRepos = new HashMap<>();
        Map<String, List<VulnerableVersion>> vulnVersions = new HashMap<>();
        m.advisories().forEach((k, adv) -> {
            String c = coordOf(k);
            advByCoord.computeIfAbsent(c, x -> new HashMap<>()).putAll(adv);
            vulnRepos.computeIfAbsent(c, x -> new HashSet<>()).addAll(m.vulnIn().get(k));
            repos.computeIfAbsent(c, x -> new HashSet<>()).addAll(m.vulnIn().get(k));
            vulnVersions.computeIfAbsent(c, x -> new ArrayList<>())
                    .add(new VulnerableVersion(versionOf(k), Vulns.of(Source.REPORT, adv.values()), m.vulnIn().get(k).size()));
        });
        Map<String, List<Recommendation>> recs = recommendations(m);

        List<CatalogEntry> out = new ArrayList<>();
        for (String c : repos.keySet()) {
            Map<String, String> adv = advByCoord.get(c);
            Map<String, String> brings = m.broughtVulns().get(c);
            int bringsJars = brings == null ? 0 : (int) brings.keySet().stream().map(s -> s.substring(0, s.indexOf("#"))).distinct().count();
            List<VulnerableVersion> vv = new ArrayList<>(vulnVersions.getOrDefault(c, List.of()));
            vv.sort(Comparator.comparing((VulnerableVersion v) -> ArtifactVersion.of(v.version())).reversed());
            Set<String> versions = m.versionsOf().getOrDefault(c, Set.of());
            out.add(new CatalogEntry(c, family(c), repos.get(c).size(), direct.getOrDefault(c, Set.of()).size(),
                    Math.max(versions.size(), vv.size()),
                    adv == null ? null : Vulns.of(Source.REPORT, adv.values()),
                    vulnRepos.getOrDefault(c, Set.of()).size(), vv, recs.getOrDefault(c, List.of()),
                    brings == null ? null : Vulns.of(Source.REPORT, brings.values()), bringsJars));
        }
        out.sort(Comparator.comparingInt((CatalogEntry e) -> -score(e.vulns()))
                .thenComparingInt(e -> -score(e.brings()))
                .thenComparingInt(e -> -e.repositories())
                .thenComparing(CatalogEntry::coordinate));
        return out;
    }

    static int score(Vulns v) {
        if (v == null) {
            return 0;
        }
        return v.critical() * 1000 + v.high() * 100 + v.medium() * 10 + v.low();
    }

    private static Map<String, List<Recommendation>> recommendations(Model m) {
        Map<String, Map<String, Set<Long>>> grouped = new HashMap<>();
        for (Rec r : m.recs()) {
            grouped.computeIfAbsent(r.coordinate(), x -> new HashMap<>()).computeIfAbsent(r.via() + "|" + r.toVersion(), x -> new HashSet<>()).add(r.projectId());
        }
        Map<String, List<Recommendation>> out = new HashMap<>();
        grouped.forEach((c, g) -> {
            List<Recommendation> list = new ArrayList<>();
            g.forEach((k, p) -> list.add(new Recommendation(k.substring(0, k.indexOf('|')), k.substring(k.indexOf('|') + 1), p.size())));
            list.sort(Comparator.comparingInt((Recommendation r) -> -r.repositories()).thenComparing(Recommendation::via));
            out.put(c, list);
        });
        return out;
    }

    /** For this jar: the versions Snyk recommends for the jar itself (direct upgrades) and the repositories. */
    private static Map<String, Set<Long>> ownRecommendations(Model m, String coordinate) {
        Map<String, Set<Long>> out = new HashMap<>();
        for (Rec r : m.recs()) {
            if (r.via().equals(coordinate)) {
                out.computeIfAbsent(r.toVersion(), x -> new HashSet<>()).add(r.projectId());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------- tree

    /** The jar version's dependency tree: what brings it in (up to the declared dependency) and what it brings in. */
    public Tree tree(String coordinate, String version) {
        Model m = model();
        String v = version == null || version.isBlank() ? mostUsed(m, coordinate) : version;
        if (v == null) {
            return new Tree(coordinate, null, "NONE", 0, 0, Vulns.UNKNOWN, List.of(), List.of(), List.of(), List.of(), Vulns.NONE, 0, Vulns.UNKNOWN);
        }
        String k = key(coordinate, v);
        boolean inPortfolio = m.children().containsKey(k) || m.usedIn().containsKey(k);

        // Collect every key the tree touches, to load the stored Snyk database rows once.
        Set<String> keys = new LinkedHashSet<>();
        keys.add(k);
        List<String[]> pomKids = inPortfolio ? List.of() : pomChildrenOf(coordinate, v);
        collect(m, k, pomKids, keys);
        Map<String, List<String>> db = storedDb(keys);

        int[] budget = {MAX_NODES};
        List<TreeNode> kids = new ArrayList<>();
        Set<String> path = new HashSet<>(Set.of(k));
        if (!pomKids.isEmpty()) {
            for (String[] c : pomKids) {
                kids.add(node(m, c[0], c[1], 1, path, budget, db));
            }
        } else {
            for (String c : m.children().getOrDefault(k, Map.of()).keySet()) {
                kids.add(node(m, coordOf(c), versionOf(c), 1, path, budget, db));
            }
        }
        kids.sort(NODE_ORDER);
        Vulns own = vulnsOf(m, k, db);
        List<Recommendation> recs = recommendations(m).getOrDefault(coordinate, List.of());
        int[] pbudget = {MAX_PARENT_NODES};
        List<ParentNode> up = parents(m, k, 0, new HashSet<>(Set.of(k)), pbudget, db);
        Map<String, Vulns> distinct = new HashMap<>();
        kids.forEach(c -> walk(c, distinct));
        distinct.remove(k);
        Vulns below = Vulns.sum(distinct.values());
        return new Tree(coordinate, v, pomKids.isEmpty() ? "PORTFOLIO" : "POM", size(m.usedIn(), k), size(m.directIn(), k),
                own, advisories(m, k), recs, kids, up, below, distinct.size(), own.plus(below));
    }

    private static final Comparator<TreeNode> NODE_ORDER = Comparator
            .comparingInt((TreeNode n) -> -score(n.rollup()))
            .thenComparing(TreeNode::coordinate);

    private void collect(Model m, String k, List<String[]> pomKids, Set<String> keys) {
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
        if (!pomKids.isEmpty()) {
            pomKids.forEach(c -> queue.add(key(c[0], c[1])));
        } else {
            queue.add(k);
        }
        while (!queue.isEmpty() && keys.size() < MAX_NODES * 2) {
            String cur = queue.poll();
            keys.add(cur);
            for (String c : m.children().getOrDefault(cur, Map.of()).keySet()) {
                if (!keys.contains(c)) {
                    queue.add(c);
                }
            }
            for (String p : m.parents().getOrDefault(cur, Map.of()).keySet()) {
                keys.add(p);
            }
        }
    }

    private TreeNode node(Model m, String coordinate, String version, int depth, Set<String> path, int[] budget, Map<String, List<String>> db) {
        String k = key(coordinate, version);
        budget[0]--;
        Vulns own = version == null || version.isBlank() ? Vulns.UNKNOWN : vulnsOf(m, k, db);
        if (path.contains(k)) {
            return new TreeNode(coordinate, version, size(m.usedIn(), k), size(m.directIn(), k), own, 0, 0, Vulns.NONE, own, true, false, List.of());
        }
        Map<String, Set<Long>> kidsOf = m.children().getOrDefault(k, Map.of());
        if (depth >= MAX_DEPTH || budget[0] <= 0) {
            return new TreeNode(coordinate, version, size(m.usedIn(), k), size(m.directIn(), k), own, 0, 0, Vulns.NONE, own, false, !kidsOf.isEmpty(), List.of());
        }
        path.add(k);
        List<TreeNode> kids = new ArrayList<>();
        for (String c : kidsOf.keySet()) {
            kids.add(node(m, coordOf(c), versionOf(c), depth + 1, path, budget, db));
        }
        path.remove(k);
        kids.sort(NODE_ORDER);
        // Roll-up: the node's own vulnerabilities plus those of every distinct jar version below it (counted once,
        // however many branches bring it in).
        Map<String, Vulns> distinct = new HashMap<>();
        kids.forEach(c -> walk(c, distinct));
        distinct.remove(k);
        Vulns below = Vulns.sum(distinct.values());
        return new TreeNode(coordinate, version, size(m.usedIn(), k), size(m.directIn(), k), own, distinct.size(), below.total(),
                below, own.plus(below), false, false, kids);
    }

    /** Every distinct vulnerable jar version in the subtree. */
    private static void walk(TreeNode n, Map<String, Vulns> vulnerable) {
        if (n.vulns().vulnerable()) {
            vulnerable.putIfAbsent(key(n.coordinate(), n.version()), n.vulns());
        }
        n.children().forEach(c -> walk(c, vulnerable));
    }

    private List<ParentNode> parents(Model m, String k, int depth, Set<String> path, int[] budget, Map<String, List<String>> db) {
        Map<String, Set<Long>> ps = m.parents().getOrDefault(k, Map.of());
        if (ps.isEmpty() || depth >= MAX_DEPTH || budget[0] <= 0) {
            return List.of();
        }
        List<Map.Entry<String, Set<Long>>> sorted = new ArrayList<>(ps.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, Set<Long>> e) -> -e.getValue().size()).thenComparing(Map.Entry::getKey));
        List<ParentNode> out = new ArrayList<>();
        for (Map.Entry<String, Set<Long>> e : sorted.subList(0, Math.min(sorted.size(), MAX_PARENTS_PER_LEVEL))) {
            String p = e.getKey();
            if (path.contains(p) || budget[0]-- <= 0) {
                continue;
            }
            path.add(p);
            List<ParentNode> up = parents(m, p, depth + 1, path, budget, db);
            path.remove(p);
            boolean truncated = up.isEmpty() && !m.parents().getOrDefault(p, Map.of()).isEmpty();
            out.add(new ParentNode(coordOf(p), versionOf(p), e.getValue().size(), size(m.directIn(), p), vulnsOf(m, p, db), truncated, up));
        }
        return out;
    }

    private List<Advisory> advisories(Model m, String k) {
        Map<String, String> adv = m.advisories().getOrDefault(k, Map.of());
        List<Advisory> out = new ArrayList<>();
        adv.keySet().forEach(id -> out.add(m.advisoryInfo().get(id)));
        out.sort(Comparator.comparingInt((Advisory a) -> rank(a.severity())).thenComparing(Advisory::title));
        return out;
    }

    private static int rank(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            default -> 3;
        };
    }

    private static String mostUsed(Model m, String coordinate) {
        String best = null;
        int n = -1;
        for (String v : m.versionsOf().getOrDefault(coordinate, Set.of())) {
            int s = size(m.usedIn(), key(coordinate, v));
            if (s > n || (s == n && ArtifactVersion.of(v).isNewerThan(ArtifactVersion.of(best)))) {
                best = v;
                n = s;
            }
        }
        if (best == null) {
            for (String k : m.advisories().keySet()) {
                if (coordOf(k).equals(coordinate) && (best == null || ArtifactVersion.of(versionOf(k)).isNewerThan(ArtifactVersion.of(best)))) {
                    best = versionOf(k);
                }
            }
        }
        return best;
    }

    /** Runtime dependencies a version's POM declares ({coordinate, version}), for versions no repository runs. */
    private List<String[]> pomChildrenOf(String coordinate, String version) {
        return pomChildren.computeIfAbsent(key(coordinate, version), x -> {
            try {
                List<String[]> out = new ArrayList<>();
                for (EffectivePomResolver.DeclaredDependency d : poms.runtimeDependencies(PackageCoordinate.parse(coordinate, PackageCoordinate.MAVEN), version)) {
                    String v = d.version();
                    if (v != null && (v.contains("$") || v.startsWith("["))) {
                        v = null;
                    }
                    out.add(new String[]{d.pkg().namespace() + ":" + d.pkg().name(), v});
                }
                return out;
            } catch (RuntimeException e) {
                return List.of();
            }
        });
    }

    // ------------------------------------------------------------------------------------------- compare

    /** Versions side by side: own vulnerabilities and those of every jar each version brings in. */
    public List<CompareColumn> compare(String coordinate, List<String> versions) {
        Model m = model();
        Map<String, Set<Long>> own = ownRecommendations(m, coordinate);
        List<CompareColumn> out = new ArrayList<>();
        for (String v : versions.stream().distinct().toList()) {
            Tree t = tree(coordinate, v);
            Map<String, Dep> flat = new TreeMap<>();
            for (TreeNode c : t.children()) {
                flatten(c, 1, c.coordinate(), flat, m);
            }
            List<Dep> deps = new ArrayList<>(flat.values());
            int c = 0, h = 0, md = 0, l = 0, vulnerable = 0, unknown = 0;
            for (Dep d : deps) {
                Vulns x = d.vulns();
                c += x.critical();
                h += x.high();
                md += x.medium();
                l += x.low();
                if (x.vulnerable()) {
                    vulnerable++;
                }
                if (x.source() == Source.UNKNOWN) {
                    unknown++;
                }
            }
            Vulns ownV = t.vulns();
            if (ownV.source() == Source.UNKNOWN) {
                Map<String, List<String>> db = storedDb(List.of(key(coordinate, v)));
                ownV = vulnsOf(m, key(coordinate, v), db);
            }
            out.add(new CompareColumn(v, t.source(), t.repositories(), own.getOrDefault(v, Set.of()).size(), ownV, t.advisories(),
                    deps, new Vulns(Source.REPORT, c, h, md, l, c + h + md + l), vulnerable, unknown));
        }
        return out;
    }

    /** One entry per transitive jar (shallowest occurrence; the most used version when repositories differ). */
    private static void flatten(TreeNode n, int depth, String via, Map<String, Dep> flat, Model m) {
        Dep prev = flat.get(n.coordinate());
        if (prev == null || depth < prev.depth()
                || (depth == prev.depth() && n.repositories() > size(m.usedIn(), key(prev.coordinate(), prev.version())))) {
            flat.put(n.coordinate(), new Dep(n.coordinate(), n.version(), depth, via, n.vulns()));
        }
        n.children().forEach(c -> flatten(c, depth + 1, via, flat, m));
    }

    public record LandscapePoint(String version, String source, int repositories, int recommendedFor, Vulns own,
                                 Vulns transitiveTotal, int vulnerableTransitive, int unknownTransitive) {
    }

    /** Every version worth charting, oldest first, with its own and brought-in vulnerabilities (no per-jar lists). */
    public List<LandscapePoint> landscape(String coordinate) {
        List<String> versions = chartVersions(coordinate);
        if (versions.size() > 80) {
            versions = versions.subList(versions.size() - 80, versions.size());
        }
        return compare(coordinate, versions).stream()
                .map(c -> new LandscapePoint(c.version(), c.source(), c.repositories(), c.recommendedFor(), c.own(),
                        c.transitiveTotal(), c.vulnerableTransitive(), c.unknownTransitive()))
                .toList();
    }

    /** Every version worth charting: in use, reported vulnerable, or recommended by Snyk for the jar itself. */
    public List<String> chartVersions(String coordinate) {
        Model m = model();
        Set<String> all = new HashSet<>(m.versionsOf().getOrDefault(coordinate, Set.of()));
        m.advisories().keySet().stream().filter(k -> coordOf(k).equals(coordinate)).forEach(k -> all.add(versionOf(k)));
        all.addAll(ownRecommendations(m, coordinate).keySet());
        List<String> out = new ArrayList<>(all);
        out.sort(Comparator.comparing(ArtifactVersion::of));
        return out;
    }

    // ------------------------------------------------------------------------------------------- roll-up per version

    /**
     * One version of a jar, or of a framework (every jar of the family at that version), with the vulnerabilities of
     * those jars ("own") and of every distinct jar version they bring in, however deep ("transitive").
     */
    public record RollupVersion(String version, int repositories, int jars, Vulns own, Vulns transitive, Vulns total,
                                int vulnerableJars, int unknownJars) {
    }

    /** A vulnerable (or not yet known) jar version inside a version's roll-up, with its advisories. */
    public record RollupJar(String coordinate, String version, boolean own, String via, int depth, int repositories,
                            Vulns vulns, List<Advisory> advisories) {
    }

    private record Closure(Set<String> roots, Map<String, String> via, Map<String, Integer> depth) {
    }

    private static Set<String> rootCoordinates(Model m, String family, String coordinate) {
        if (coordinate != null && !coordinate.isBlank()) {
            return Set.of(coordinate);
        }
        Set<String> out = new HashSet<>();
        m.versionsOf().keySet().forEach(c -> {
            if (family(c).equals(family)) {
                out.add(c);
            }
        });
        return out;
    }

    /** The root jar versions at this version, and everything they bring in (breadth first: the shallowest path wins). */
    private static Closure closure(Model m, Set<String> rootCoords, String version) {
        Set<String> roots = new LinkedHashSet<>();
        for (String c : rootCoords) {
            if (m.versionsOf().getOrDefault(c, Set.of()).contains(version)) {
                roots.add(key(c, version));
            }
        }
        Map<String, String> via = new LinkedHashMap<>();
        Map<String, Integer> depth = new HashMap<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
        for (String r : roots) {
            via.put(r, coordOf(r));
            depth.put(r, 0);
            queue.add(r);
        }
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String c : m.children().getOrDefault(cur, Map.of()).keySet()) {
                if (!via.containsKey(c)) {
                    via.put(c, via.get(cur));
                    depth.put(c, depth.get(cur) + 1);
                    queue.add(c);
                }
            }
        }
        return new Closure(roots, via, depth);
    }

    /** Every version of the jar (or framework) in use, each with its own and brought-in vulnerabilities, oldest first. */
    public List<RollupVersion> rollup(String family, String coordinate) {
        Model m = model();
        Set<String> rootCoords = rootCoordinates(m, family, coordinate);
        Set<String> versions = new HashSet<>();
        rootCoords.forEach(c -> versions.addAll(m.versionsOf().getOrDefault(c, Set.of())));
        Map<String, Closure> closures = new HashMap<>();
        Set<String> allKeys = new HashSet<>();
        for (String v : versions) {
            Closure cl = closure(m, rootCoords, v);
            closures.put(v, cl);
            allKeys.addAll(cl.via().keySet());
        }
        Map<String, List<String>> db = storedDb(allKeys);
        List<RollupVersion> out = new ArrayList<>();
        closures.forEach((v, cl) -> {
            List<Vulns> own = new ArrayList<>();
            List<Vulns> trans = new ArrayList<>();
            int vulnerable = 0;
            int unknown = 0;
            for (String k : cl.via().keySet()) {
                Vulns x = vulnsOf(m, k, db);
                if (x.source() == Source.UNKNOWN) {
                    unknown++;
                    continue;
                }
                if (x.vulnerable()) {
                    vulnerable++;
                }
                (rootCoords.contains(coordOf(k)) ? own : trans).add(x);
            }
            Set<Long> repos = new HashSet<>();
            cl.roots().forEach(r -> repos.addAll(m.usedIn().getOrDefault(r, Set.of())));
            Vulns o = Vulns.sum(own);
            Vulns t = Vulns.sum(trans);
            out.add(new RollupVersion(v, repos.size(), cl.roots().size(), o, t, o.plus(t), vulnerable, unknown));
        });
        out.sort(Comparator.comparing((RollupVersion r) -> ArtifactVersion.of(r.version())));
        return out;
    }

    /** The vulnerable and not-yet-known jar versions that make up one version's roll-up, worst first. */
    public List<RollupJar> rollupDetail(String family, String coordinate, String version) {
        Model m = model();
        Set<String> rootCoords = rootCoordinates(m, family, coordinate);
        Closure cl = closure(m, rootCoords, version);
        Map<String, List<SnykVersionVulnsService.Vuln>> dbFull = storedDbVulns(cl.via().keySet());
        Map<String, List<String>> db = new HashMap<>();
        dbFull.forEach((k, l) -> db.put(k, l.stream().map(SnykVersionVulnsService.Vuln::severity).toList()));
        List<RollupJar> out = new ArrayList<>();
        cl.via().forEach((k, via) -> {
            Vulns x = vulnsOf(m, k, db);
            if (!x.vulnerable() && x.source() != Source.UNKNOWN) {
                return;
            }
            List<Advisory> adv = x.source() == Source.SNYK_DB
                    ? dbFull.getOrDefault(k, List.of()).stream().map(d -> new Advisory(d.id(), d.severity(), d.title()))
                            .sorted(Comparator.comparingInt((Advisory a) -> rank(a.severity())).thenComparing(Advisory::title)).toList()
                    : advisories(m, k);
            out.add(new RollupJar(coordOf(k), versionOf(k), rootCoords.contains(coordOf(k)), via, cl.depth().get(k),
                    size(m.usedIn(), k), x, adv));
        });
        out.sort(Comparator.comparingInt((RollupJar j) -> -score(j.vulns())).thenComparing(RollupJar::coordinate));
        return out;
    }

    /**
     * A node of a version's breakdown. {@code vulns} is always the node's full subtotal (itself plus everything below),
     * so the numbers on screen add up without any arithmetic in the browser; {@code own} is the jar's own share.
     */
    public record BreakdownNode(String kind, String name, String coordinate, String version, int repositories,
                                Vulns vulns, Vulns own, List<BreakdownNode> children, List<Advisory> advisories) {
    }

    /**
     * One version's roll-up as a tree: version -> root jars (the family's jars, or the jar itself) -> what each brings
     * in, grouped by family -> jar versions with their advisories. Every brought-in jar version sits under exactly one
     * root (the shortest path), so the children always add up to the parent and the root equals the roll-up total.
     * Clean branches are left out; jars Snyk knows nothing about count as zero.
     */
    public BreakdownNode rollupBreakdown(String family, String coordinate, String version) {
        Model m = model();
        Set<String> rootCoords = rootCoordinates(m, family, coordinate);
        Closure cl = closure(m, rootCoords, version);
        Map<String, List<SnykVersionVulnsService.Vuln>> dbFull = storedDbVulns(cl.via().keySet());
        Map<String, List<String>> db = new HashMap<>();
        dbFull.forEach((k, l) -> db.put(k, l.stream().map(SnykVersionVulnsService.Vuln::severity).toList()));

        // brought-in, vulnerable jar versions per root coordinate
        Map<String, List<BreakdownNode>> brought = new HashMap<>();
        Map<String, Vulns> rootOwn = new HashMap<>();
        cl.via().forEach((k, via) -> {
            Vulns x = vulnsOf(m, k, db);
            if (x.source() == Source.UNKNOWN) {
                x = Vulns.NONE;
            }
            if (cl.roots().contains(k)) {
                rootOwn.put(coordOf(k), x);
                return;
            }
            if (!x.vulnerable()) {
                return;
            }
            List<Advisory> adv = advisoriesOf(m, k, x, dbFull);
            brought.computeIfAbsent(via, x2 -> new ArrayList<>())
                    .add(new BreakdownNode("JAR", artifactOf(coordOf(k)), coordOf(k), versionOf(k), size(m.usedIn(), k), x, x, List.of(), adv));
        });

        List<BreakdownNode> roots = new ArrayList<>();
        for (String r : cl.roots()) {
            String rc = coordOf(r);
            Vulns own = rootOwn.getOrDefault(rc, Vulns.NONE);
            List<BreakdownNode> groups = groupByFamily(brought.getOrDefault(rc, List.of()));
            Vulns sub = own.plus(Vulns.sum(groups.stream().map(BreakdownNode::vulns).toList()));
            if (!sub.vulnerable()) {
                continue;
            }
            roots.add(new BreakdownNode("JAR", artifactOf(rc), rc, version, size(m.usedIn(), r), sub, own, groups,
                    own.vulnerable() ? advisoriesOf(m, r, vulnsOf(m, r, db), dbFull) : List.of()));
        }
        sortNodes(roots);
        Vulns total = Vulns.sum(roots.stream().map(BreakdownNode::vulns).toList());
        String title = coordinate != null && !coordinate.isBlank() ? artifactOf(coordinate) : family;
        return new BreakdownNode("VERSION", title, coordinate, version, 0, total, Vulns.NONE, roots, List.of());
    }

    /** Jars of one family become a FAMILY node (with the family's subtotal) when there are two or more of them. */
    private static List<BreakdownNode> groupByFamily(List<BreakdownNode> jars) {
        Map<String, List<BreakdownNode>> byFamily = new LinkedHashMap<>();
        jars.forEach(j -> byFamily.computeIfAbsent(family(j.coordinate()), f -> new ArrayList<>()).add(j));
        List<BreakdownNode> out = new ArrayList<>();
        byFamily.forEach((f, list) -> {
            sortNodes(list);
            if (list.size() == 1 || f.equals("Other")) {
                out.addAll(list);
            } else {
                Vulns sub = Vulns.sum(list.stream().map(BreakdownNode::vulns).toList());
                out.add(new BreakdownNode("FAMILY", f, null, null, 0, sub, Vulns.NONE, list, List.of()));
            }
        });
        sortNodes(out);
        return out;
    }

    private List<Advisory> advisoriesOf(Model m, String key, Vulns x, Map<String, List<SnykVersionVulnsService.Vuln>> dbFull) {
        return x.source() == Source.SNYK_DB
                ? dbFull.getOrDefault(key, List.of()).stream().map(d -> new Advisory(d.id(), d.severity(), d.title()))
                        .sorted(Comparator.comparingInt((Advisory a) -> rank(a.severity())).thenComparing(Advisory::title)).toList()
                : advisories(m, key);
    }

    private static void sortNodes(List<BreakdownNode> list) {
        list.sort(Comparator.comparingInt((BreakdownNode n) -> -score(n.vulns())).thenComparing(BreakdownNode::name));
    }

    private static String artifactOf(String coordinate) {
        int i = coordinate.indexOf(':');
        return i < 0 ? coordinate : coordinate.substring(i + 1);
    }

    // ------------------------------------------------------------------------------------------- families

    private static final List<String[]> FAMILIES = List.of(
            new String[]{"org.springframework.boot", "Spring Boot"},
            new String[]{"org.springframework.security", "Spring Security"},
            new String[]{"org.springframework.cloud", "Spring Cloud"},
            new String[]{"org.springframework.data", "Spring Data"},
            new String[]{"org.springframework.", "Spring (other projects)"},
            new String[]{"com.alibaba.cloud", "Spring Cloud Alibaba"},
            new String[]{"com.fasterxml.jackson", "Jackson"},
            new String[]{"tools.jackson", "Jackson"},
            new String[]{"io.netty", "Netty"},
            new String[]{"org.apache.tomcat", "Tomcat"},
            new String[]{"org.eclipse.jetty", "Jetty"},
            new String[]{"io.undertow", "Undertow"},
            new String[]{"ch.qos.logback", "Logging"},
            new String[]{"org.apache.logging", "Logging"},
            new String[]{"log4j", "Logging"},
            new String[]{"org.slf4j", "Logging"},
            new String[]{"org.hibernate", "Hibernate"},
            new String[]{"org.mybatis", "MyBatis"},
            new String[]{"com.baomidou", "MyBatis"},
            new String[]{"org.apache.dubbo", "Dubbo"},
            new String[]{"com.alibaba.nacos", "Nacos"},
            new String[]{"com.alibaba", "Alibaba libraries"},
            new String[]{"org.apache.shiro", "Shiro"},
            new String[]{"org.apache.poi", "Apache POI"},
            new String[]{"org.apache.kafka", "Kafka"},
            new String[]{"org.apache.httpcomponents", "Apache HttpClient"},
            new String[]{"org.apache.commons", "Apache Commons"},
            new String[]{"commons-", "Apache Commons"},
            new String[]{"org.apache.zookeeper", "ZooKeeper"},
            new String[]{"org.apache.curator", "ZooKeeper"},
            new String[]{"com.google", "Google (Guava, Gson, Protobuf)"},
            new String[]{"org.bouncycastle", "Bouncy Castle"},
            new String[]{"org.yaml", "SnakeYAML"},
            new String[]{"io.projectreactor", "Reactor"},
            new String[]{"io.micrometer", "Micrometer"},
            new String[]{"org.elasticsearch", "Elasticsearch"},
            new String[]{"co.elastic", "Elasticsearch"},
            new String[]{"io.grpc", "gRPC"},
            new String[]{"com.squareup", "OkHttp"},
            new String[]{"io.swagger", "Swagger / OpenAPI"},
            new String[]{"org.springdoc", "Swagger / OpenAPI"},
            new String[]{"io.springfox", "Swagger / OpenAPI"},
            new String[]{"org.quartz-scheduler", "Quartz"},
            new String[]{"mysql", "JDBC drivers"},
            new String[]{"com.mysql", "JDBC drivers"},
            new String[]{"org.postgresql", "JDBC drivers"},
            new String[]{"com.h2database", "JDBC drivers"},
            new String[]{"org.mariadb", "JDBC drivers"},
            new String[]{"com.oracle", "JDBC drivers"},
            new String[]{"jakarta.", "Jakarta / Java EE"},
            new String[]{"javax.", "Jakarta / Java EE"},
            new String[]{"org.glassfish", "Jakarta / Java EE"});

    /** The group id prefix a family's jars share (the first one listed for it), e.g. "org.apache.tomcat". */
    static String familyPrefix(String family) {
        if ("Spring Framework".equals(family)) {
            return "org.springframework";
        }
        for (String[] f : FAMILIES) {
            if (f[1].equals(family)) {
                return f[0].endsWith(".") || f[0].endsWith("-") ? f[0].substring(0, f[0].length() - 1) : f[0];
            }
        }
        return null;
    }

    /** The framework or library family a jar belongs to, by its group id. */
    static String family(String coordinate) {
        String g = coordinate.contains(":") ? coordinate.substring(0, coordinate.indexOf(':')) : coordinate;
        if (g.equals("org.springframework")) {
            return "Spring Framework";
        }
        for (String[] f : FAMILIES) {
            if (g.equals(f[0]) || g.startsWith(f[0]) && (f[0].endsWith(".") || f[0].endsWith("-") || g.charAt(f[0].length()) == '.')) {
                return f[1];
            }
        }
        return "Other";
    }
}
