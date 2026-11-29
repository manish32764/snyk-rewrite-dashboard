package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Solution;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformBom;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformCaveats;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The portfolio's compatibility matrix: every Spring Boot related step of every repository (a Boot bump, or a
 * Boot-property override on a Boot release) reduced to the few combinations that actually occur -
 * <b>Spring Boot target x web server</b> - each carrying the standard override versions of that line and the
 * union of starters its repositories use. One reference twin app per combination proves all of those steps at once.
 * <p>
 * Coverage of a step is judged against the snapshot a reference run actually tested: same Boot version and web
 * server, every override of the step present at the same or a newer patch of the same line, and every starter of
 * the repository included.
 */
@Service
public class ReferenceMatrixService {

    private static final Logger log = LoggerFactory.getLogger(ReferenceMatrixService.class);
    private static final Duration CACHE = Duration.ofSeconds(90);
    /** Starters that need configuration a generic app cannot provide; repositories using them are not fully covered. */
    private static final Set<String> UNSUPPORTED = Set.of("spring-boot-starter-data-r2dbc",
            "spring-boot-starter-oauth2-authorization-server", "spring-boot-starter-security-oauth2-authorization-server");
    private static final Set<String> NEEDS_DATABASE = Set.of("spring-boot-starter-jdbc", "spring-boot-starter-data-jpa",
            "spring-boot-starter-data-jdbc", "spring-boot-starter-batch");

    /** A Boot-property / dependencyManagement override and how the repositories' plans ask for it. */
    public record Override(String key, boolean property, String version, Map<String, Integer> requested) {
    }

    public record RepoRef(long projectId, String slug, List<String> groupIds, int steps, Set<String> starters) {
    }

    public record Reference(String key, String bootVersion, String container, List<Override> overrides,
                            List<String> starters, List<RepoRef> repos, int steps, int stepsProven, String blocked,
                            ReferenceRunStore.Run latest, ReferenceRunStore.Run lastPassed) {
    }

    public record Uncovered(long projectId, String slug, String groupId, String action, String reason) {
    }

    public record Summary(int references, int repositories, int steps, int stepsProven, int uncoveredSteps) {
    }

    public record Matrix(Summary summary, List<Reference> references, List<Uncovered> uncovered, Instant computedAt) {
    }

    /** How a repository step relates to the reference apps. */
    public record Coverage(String groupId, String referenceKey, boolean covered, String reason, Long runId,
                           String verdict, Instant provenAt) {
    }

    private final UpgradeGroupService fixPlans;
    private final ProjectService projects;
    private final RepositoryStarters starters;
    private final PlatformBom boot;
    private final ReferenceRunStore store;
    private final TwinRunner twins;
    private final BuildTools tools;
    private final JsonMapper json;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "reference-apps");
        t.setDaemon(true);
        return t;
    });
    private volatile Matrix cached;

    public ReferenceMatrixService(UpgradeGroupService fixPlans, ProjectService projects, RepositoryStarters starters,
                                  PlatformBom boot, ReferenceRunStore store, TwinRunner twins, BuildTools tools, JsonMapper json) {
        this.fixPlans = fixPlans;
        this.projects = projects;
        this.starters = starters;
        this.boot = boot;
        this.store = store;
        this.twins = twins;
        this.tools = tools;
        this.json = json;
    }

    // --------------------------------------------------------------------------------------------- the matrix

    public Matrix matrix() {
        Matrix m = cached;
        if (m != null && m.computedAt().plus(CACHE).isAfter(Instant.now())) {
            return withRuns(m);
        }
        m = compute();
        cached = m;
        return withRuns(m);
    }

    private static final class Builder {
        final String bootVersion;
        final String container;
        final Map<String, String> overrides = new TreeMap<>();
        final Map<String, Boolean> isProperty = new HashMap<>();
        final Map<String, Map<String, Integer>> requested = new TreeMap<>();
        final Set<String> starters = new TreeSet<>();
        final Map<Long, RepoRef> repos = new LinkedHashMap<>();
        int steps;

        Builder(String bootVersion, String container) {
            this.bootVersion = bootVersion;
            this.container = container;
        }

        void override(String key, String version, boolean property) {
            overrides.merge(key, version, (a, b) -> ArtifactVersion.of(b).isNewerThan(ArtifactVersion.of(a)) ? b : a);
            isProperty.put(key, property);
            requested.computeIfAbsent(key, k -> new TreeMap<>()).merge(version, 1, Integer::sum);
        }
    }

    private Matrix compute() {
        long started = System.nanoTime();
        Map<String, Builder> builders = new TreeMap<>();
        List<Uncovered> uncovered = new ArrayList<>();
        for (RepoFixPlan plan : fixPlans.plans(List.of())) {
            if (plan.bootVersion() == null) {
                continue;
            }
            Set<String> repoStarters = startersOf(plan.projectId());
            String container = RepositoryStarters.container(repoStarters);
            for (Solution s : plan.solutions()) {
                UpgradeGroup g = s.group();
                if (g.kind() != UpgradeGroup.Kind.SPRING_BOOT && g.kind() != UpgradeGroup.Kind.BOOT_PROPERTY) {
                    continue;
                }
                StepState state = StepState.of(plan, g.id());
                if (state.bootVersion() == null || ArtifactVersion.of(state.bootVersion()).major() < 2) {
                    uncovered.add(new Uncovered(plan.projectId(), plan.slug(), g.id(), g.action(),
                            "Spring Boot 1.x needs a Java 8 runtime; reference apps run on Java 17."));
                    continue;
                }
                Builder b = builders.computeIfAbsent(state.bootVersion() + "-" + container, k -> new Builder(state.bootVersion(), container));
                state.properties().forEach((k, v) -> b.override(k, v, true));
                state.managed().forEach((k, v) -> b.override(k, v, false));
                b.starters.addAll(footprint(repoStarters));
                b.steps++;
                RepoRef prev = b.repos.get(plan.projectId());
                List<String> ids = new ArrayList<>(prev == null ? List.of() : prev.groupIds());
                ids.add(g.id());
                b.repos.put(plan.projectId(), new RepoRef(plan.projectId(), plan.slug(), ids, ids.size(), footprint(repoStarters)));
            }
        }
        List<Reference> refs = new ArrayList<>();
        builders.forEach((key, b) -> {
            Map<String, String> managed = boot.managedVersions(b.bootVersion);
            List<String> usable = b.starters.stream()
                    .filter(st -> !UNSUPPORTED.contains(st))
                    .filter(st -> managed.isEmpty() || managed.containsKey("org.springframework.boot:" + st))
                    .toList();
            List<Override> overrides = b.overrides.entrySet().stream()
                    .map(e -> new Override(e.getKey(), b.isProperty.get(e.getKey()), e.getValue(), b.requested.get(e.getKey())))
                    .toList();
            List<RepoRef> repos = b.repos.values().stream().sorted(Comparator.comparing(RepoRef::slug)).toList();
            refs.add(new Reference(key, b.bootVersion, b.container, overrides, usable, repos, b.steps, 0,
                    PlatformCaveats.unsupportedServer(b.container, managed), null, null));
        });
        refs.sort(Comparator.comparingInt(Reference::steps).reversed());
        int repoCount = (int) refs.stream().flatMap(r -> r.repos().stream()).map(RepoRef::projectId).distinct().count();
        log.info("Reference matrix: {} combinations over {} repositories in {} ms", refs.size(), repoCount,
                (System.nanoTime() - started) / 1_000_000);
        return new Matrix(new Summary(refs.size(), repoCount, refs.stream().mapToInt(Reference::steps).sum(), 0, uncovered.size()),
                List.copyOf(refs), List.copyOf(uncovered), Instant.now());
    }

    /** Attaches the latest run of each combination and counts the steps a passed run proves. */
    private Matrix withRuns(Matrix m) {
        Map<String, ReferenceRunStore.Run> latest = store.latestByKey();
        Map<String, ReferenceRunStore.Run> passed = store.latestPassedByKey();
        int proven = 0;
        List<Reference> refs = new ArrayList<>();
        for (Reference r : m.references()) {
            ReferenceRunStore.Run p = passed.get(r.key());
            // A repository's changes are proven when the passed app contained all of its starters.
            int here = 0;
            if (p != null) {
                Tested tested = tested(p.spec());
                here = r.repos().stream().filter(repo -> tested.starters().containsAll(repo.starters())).mapToInt(RepoRef::steps).sum();
            }
            proven += here;
            refs.add(new Reference(r.key(), r.bootVersion(), r.container(), r.overrides(), r.starters(), r.repos(), r.steps(), here,
                    r.blocked(), latest.get(r.key()), p));
        }
        Summary s = m.summary();
        return new Matrix(new Summary(s.references(), s.repositories(), s.steps(), proven, s.uncoveredSteps()), refs,
                m.uncovered(), m.computedAt());
    }

    // ------------------------------------------------------------------------------------- coverage of a repo

    public Map<String, Coverage> coverage(long projectId) {
        return coverage(projectId, UpgradeGroupService.Scenario.NONE);
    }

    public Map<String, Coverage> coverage(long projectId, UpgradeGroupService.Scenario scenario) {
        var project = projects.get(projectId);
        RepoFixPlan plan = fixPlans.plan(projectId, scenario);
        Map<String, Coverage> out = new LinkedHashMap<>();
        if (plan.bootVersion() == null) {
            return out;
        }
        Set<String> footprint = footprint(startersOf(project.getId()));
        String container = RepositoryStarters.container(startersOf(project.getId()));
        Map<String, ReferenceRunStore.Run> passed = store.latestPassedByKey();
        Map<String, ReferenceRunStore.Run> latest = store.latestByKey();
        for (Solution s : plan.solutions()) {
            UpgradeGroup g = s.group();
            if (g.kind() != UpgradeGroup.Kind.SPRING_BOOT && g.kind() != UpgradeGroup.Kind.BOOT_PROPERTY) {
                continue;
            }
            StepState state = StepState.of(plan, g.id());
            if (state.bootVersion() == null || ArtifactVersion.of(state.bootVersion()).major() < 2) {
                out.put(g.id(), new Coverage(g.id(), null, false, "Spring Boot 1.x is not covered by reference apps.", null, null, null));
                continue;
            }
            String key = state.bootVersion() + "-" + container;
            String blocked = PlatformCaveats.unsupportedServer(container, boot.managedVersions(state.bootVersion()));
            if (blocked != null) {
                out.put(g.id(), new Coverage(g.id(), key, false, blocked, null, "BLOCKED", null));
                continue;
            }
            ReferenceRunStore.Run run = passed.get(key);
            if (run == null) {
                ReferenceRunStore.Run any = latest.get(key);
                out.put(g.id(), new Coverage(g.id(), key, false, any == null
                        ? "The reference app for Spring Boot " + state.bootVersion() + " (" + container + ") has not been run yet."
                        : "The reference app's latest run did not pass (" + (any.verdict() == null ? any.status() : any.verdict()).toLowerCase() + ").",
                        any == null ? null : any.id(), any == null ? null : any.verdict(), null));
                continue;
            }
            Tested tested = tested(run.spec());
            List<String> gaps = new ArrayList<>();
            state.properties().forEach((k, v) -> gap(tested.overrides(), k, v).ifPresent(gaps::add));
            state.managed().forEach((k, v) -> gap(tested.overrides(), k, v).ifPresent(gaps::add));
            List<String> missingStarters = footprint.stream().filter(st -> !tested.starters().contains(st)).toList();
            if (!missingStarters.isEmpty()) {
                gaps.add("starters not in the reference app: " + String.join(", ", missingStarters));
            }
            out.put(g.id(), new Coverage(g.id(), key, gaps.isEmpty(), gaps.isEmpty()
                    ? "Proven by the reference app for Spring Boot " + state.bootVersion() + " (" + container + ")."
                    : String.join("; ", gaps), run.id(), run.verdict(), run.finishedAt()));
        }
        return out;
    }

    private record Tested(Map<String, String> overrides, Set<String> starters) {
    }

    private Tested tested(JsonNode spec) {
        Map<String, String> overrides = new HashMap<>();
        spec.path("overrides").properties().forEach(e -> overrides.put(e.getKey(), e.getValue().asString("")));
        spec.path("pins").properties().forEach(e -> overrides.put(e.getKey(), e.getValue().asString("")));
        Set<String> st = new TreeSet<>();
        spec.path("starters").forEach(n -> st.add(n.asString("")));
        return new Tested(overrides, st);
    }

    /** Null when {@code tested} carries {@code key} at the same or a newer patch of the same line. */
    private static Optional<String> gap(Map<String, String> tested, String key, String version) {
        String t = tested.get(key);
        if (t == null) {
            return Optional.of(key + " " + version + " was not part of the reference app");
        }
        ArtifactVersion tv = ArtifactVersion.of(t);
        ArtifactVersion v = ArtifactVersion.of(version);
        if (!tv.sameLine(v)) {
            return Optional.of(key + ": reference tested " + t + ", this step needs " + version + " (another line)");
        }
        if (v.isNewerThan(tv)) {
            return Optional.of(key + ": reference tested " + t + ", this step needs the newer " + version);
        }
        return Optional.empty();
    }

    private Set<String> startersOf(long projectId) {
        var project = projects.get(projectId);
        return projects.locateWorkspace(project).map(starters::of).orElse(Set.of());
    }

    private static Set<String> footprint(Set<String> repoStarters) {
        Set<String> out = new TreeSet<>(repoStarters);
        out.removeAll(RepositoryStarters.NOT_FOOTPRINT);
        out.removeAll(UNSUPPORTED);
        return out;
    }

    // ------------------------------------------------------------------------------------------------- runs

    public ReferenceRunStore.Run run(String key) {
        Reference ref = matrix().references().stream().filter(r -> r.key().equals(key)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Reference combination", key));
        if (ref.blocked() != null) {
            throw new DomainRuleViolationException(ref.blocked());
        }
        Optional<ReferenceRunStore.Run> active = store.active(key);
        if (active.isPresent()) {
            return active.get();
        }
        Map<String, Object> spec = new LinkedHashMap<>();
        Map<String, String> overrides = new TreeMap<>();
        Map<String, String> pins = new TreeMap<>();
        ref.overrides().forEach(o -> (o.property() ? overrides : pins).put(o.key(), o.version()));
        spec.put("overrides", overrides);
        spec.put("pins", pins);
        spec.put("starters", ref.starters());
        spec.put("repositories", ref.repos().size());
        long id = store.insert(key, ref.bootVersion(), ref.container(), json.writeValueAsString(spec));
        executor.submit(() -> execute(id, ref, overrides, pins));
        return store.get(id);
    }

    /** Queues every combination that has no passed run for its current definition. */
    public List<ReferenceRunStore.Run> runAll() {
        Matrix m = matrix();
        List<ReferenceRunStore.Run> out = new ArrayList<>();
        for (Reference r : m.references()) {
            if (r.blocked() != null) {
                continue;
            }
            boolean upToDate = r.lastPassed() != null && covers(tested(r.lastPassed().spec()), r);
            if (!upToDate) {
                out.add(run(r.key()));
            }
        }
        if (out.isEmpty()) {
            throw new DomainRuleViolationException("Every reference app has already passed with its current definition.");
        }
        return out;
    }

    private static boolean covers(Tested t, Reference r) {
        return t.starters().containsAll(r.starters())
                && r.overrides().stream().allMatch(o -> gap(t.overrides(), o.key(), o.version()).isEmpty());
    }

    public ReferenceRunStore.Run get(long id) {
        return store.get(id);
    }

    private void execute(long id, Reference ref, Map<String, String> overrides, Map<String, String> pins) {
        store.running(id);
        Path dir = null;
        try {
            dir = Files.createDirectories(tools.workDir().resolve("reference-" + id));
            Map<String, String> managed = boot.managedVersions(ref.bootVersion());
            String web = managed.isEmpty() || managed.containsKey("org.springframework.boot:spring-boot-starter-web")
                    ? "spring-boot-starter-web" : "spring-boot-starter-webmvc";
            boolean security = ref.starters().stream().anyMatch(st -> st.contains("security") || st.contains("oauth2"));
            boolean database = ref.starters().stream().anyMatch(NEEDS_DATABASE::contains);
            TwinApp.Spec spec = referenceSpec(ref);
            TwinRunner.Outcome outcome = twins.run(dir, ref.bootVersion(), 17, overrides, pins, spec,
                    new TwinApp.Options(web, ref.container(), security, database),
                    "Spring Boot " + ref.bootVersion() + " with these overrides and " + ref.starters().size()
                            + " starters builds, starts and serves every probe.",
                    p -> store.progress(id, p));
            Map<String, Object> result = new LinkedHashMap<>(outcome.result());
            result.put("summary", outcome.summary());
            result.put("probesDefinition", spec.probes());
            store.finish(id, outcome.verdict(), json.writeValueAsString(result), outcome.logTail());
        } catch (Exception e) {
            log.warn("Reference run {} failed", id, e);
            store.fail(id, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    /** Fixed probes and settings: the generic web behaviour every repository relies on. */
    private static TwinApp.Spec referenceSpec(Reference ref) {
        List<Map<String, String>> deps = ref.starters().stream().map(st -> {
            Map<String, String> d = new LinkedHashMap<>();
            d.put("groupId", "org.springframework.boot");
            d.put("artifactId", st);
            return d;
        }).toList();
        Map<String, String> props = new LinkedHashMap<>();
        props.put("spring.servlet.multipart.max-file-size", "10MB");
        props.put("spring.servlet.multipart.max-request-size", "12MB");
        props.put("spring.liquibase.enabled", "false");
        props.put("spring.flyway.enabled", "false");
        props.put("spring.batch.job.enabled", "false");
        props.put("spring.sql.init.mode", "never");
        props.put("spring.jpa.open-in-view", "false");
        props.put("management.health.defaults.enabled", "false");
        // Settings that must accompany an override (learned from reference runs) are part of what is tested.
        ref.overrides().stream().filter(Override::property)
                .flatMap(o -> PlatformCaveats.companions(o.key(), o.version()).stream())
                .forEach(c -> props.put(c.property(), c.value()));
        List<TwinApp.Probe> probes = List.of(
                new TwinApp.Probe("Application responds", "PING", 0, 200, "the app started and serves requests"),
                new TwinApp.Probe("100 request parameters", "PARAMS", 100, 200, "parameter parsing in the web server"),
                new TwinApp.Probe("JSON round trip (50 fields)", "JSON", 50, 200, "Jackson reading and writing"),
                new TwinApp.Probe("5 MB upload (under the 10 MB limit)", "MULTIPART", 5L * 1024 * 1024, 200, "multipart handling"),
                new TwinApp.Probe("11 MB upload (over the 10 MB limit)", "MULTIPART", 11L * 1024 * 1024, 0, "the size limit is still enforced"));
        return new TwinApp.Spec(ref.bootVersion(), null, deps, List.of(), props, probes,
                "Reference app for " + ref.repos().size() + " repositories", List.of());
    }

    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        int n = store.failInterrupted();
        if (n > 0) {
            log.info("Marked {} interrupted reference run(s) as failed", n);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
