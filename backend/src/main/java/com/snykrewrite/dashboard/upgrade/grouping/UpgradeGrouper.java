package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup.Kind;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup.Member;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup.Step;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Domain service: turns a repository's vulnerable jars into the few build changes that fix them, the way teams
 * actually upgrade - never jar by jar.
 * <p>
 * Every open vulnerability is assigned to exactly one solution, in order of preference:
 * <ol>
 *   <li><b>Spring Boot</b> - if the repository uses Boot and its BOM manages the jar (directly or transitively):
 *       the Boot release on the current line that fixes the most; then patch-level overrides of single Boot-managed
 *       versions for what that line still ships vulnerable; then one step per later Boot major (2.7 → 3.x → 4.x),
 *       as Spring's own migration guides recommend.</li>
 *   <li><b>Release train</b> - a family released under one version (Spring Framework, Netty, Jackson...) moves as
 *       one, together with the transitive jars its members pull in; a standalone jar the repository declares is
 *       upgraded directly.</li>
 *   <li><b>Parent upgrade</b> - a transitive jar is fixed by upgrading the direct dependency that pulls it in
 *       (the scanner's upgrade path), grouped per parent.</li>
 *   <li><b>Version pin</b> - last resort, only when no release of the parent brings a fixed version.</li>
 * </ol>
 * Each solution starts on its current major line; a later major follows as a separate, dependent step for what
 * the line cannot fix. Version choice: the candidate that removes the most weighted risk; ties go to the lowest
 * version (least change). Pre-releases are never suggested.
 */
public final class UpgradeGrouper {

    /** A jar no release fixes yet, with what to do instead (see {@link KnownReplacements}). */
    public record Unfixed(String packageName, String installedVersion, boolean direct, String via, SeverityCounts open,
                          String advice) {
    }

    /** @param bootVersion the Spring Boot version the repository uses today, null when it does not use Boot */
    public record Result(List<UpgradeGroup> groups, List<Unfixed> noFix, String bootVersion) {
    }

    private static final Pattern FLAVOUR = Pattern.compile(".*?(-jre|-android|-jdk\\d+)$");

    private static final String CLOUD_GROUP = "org.springframework.cloud";
    private static final String CLOUD_BOM = CLOUD_GROUP + ":spring-cloud-dependencies";

    private final PlatformBom boot;
    private final ArtifactVersions versions;
    private final SpringCloudReleases cloud;

    public UpgradeGrouper(PlatformBom boot) {
        this(boot, ArtifactVersions.ANY);
    }

    public UpgradeGrouper(PlatformBom boot, ArtifactVersions versions) {
        this(boot, versions, SpringCloudReleases.NONE);
    }

    public UpgradeGrouper(PlatformBom boot, ArtifactVersions versions, SpringCloudReleases cloud) {
        this.versions = Objects.requireNonNull(versions);
        this.boot = Objects.requireNonNull(boot);
        this.cloud = Objects.requireNonNull(cloud);
    }

    public Result group(List<VulnerableDependency> deps) {
        return group(deps, Constraints.NONE);
    }

    /** The plan within the team's decisions (Java release, how far Spring Boot moves). */
    public Result group(List<VulnerableDependency> deps, Constraints constraints) {
        Session s = new Session(deps, constraints);
        bootLayer(s);
        cloudLayer(s);
        trainLayer(s);
        parentLayer(s);
        pinLayer(s);
        consolidate(s);
        return new Result(List.copyOf(s.groups), s.unfixed(), currentBoot(s).orElse(null));
    }

    // ---------------------------------------------------------------------------------------------- Spring Boot

    /** Today's Boot version: from Boot jars that are vulnerable, or from the Boot starters that pull vulnerable jars in. */
    private static Optional<String> currentBoot(Session s) {
        return s.deps.stream()
                .flatMap(d -> Stream.concat(
                        isBoot(d.pkg().namespace()) ? Stream.of(d.installedVersion()) : Stream.empty(),
                        d.issues().stream().filter(i -> isBoot(i.introducedThrough())).map(VulnerableIssue::introducedThroughVersion)))
                .filter(Objects::nonNull)
                .max(Comparator.comparing(ArtifactVersion::of));
    }

    private void bootLayer(Session s) {
        Optional<String> current = currentBoot(s);
        if (current.isEmpty()) {
            return;
        }
        String bootNow = current.get();
        List<String> candidates = boot.candidatesAfter(bootNow).stream().filter(s.constraints::allowsBoot).toList();
        Function<String, Set<Long>> fixedAt = release -> {
            Map<String, String> managed = boot.managedVersions(release);
            Set<Long> fixed = new HashSet<>();
            for (VulnerableDependency d : s.deps) {
                String v = bootVersionOf(d, release, managed);
                for (VulnerableIssue i : s.open(d)) {
                    if (v != null && i.hasOwnFix() && FixCoverage.fixedAt(i, v)
                            || isBoot(i.introducedThrough()) && FixCoverage.fixedByParentAt(i, release)) {
                        fixed.add(i.issueId());
                    }
                }
            }
            return fixed;
        };
        ArtifactVersion now = ArtifactVersion.of(bootNow);

        if (!s.constraints.interimOverrides()) {
            directBoot(s, candidates, bootNow, now, fixedAt);
            return;
        }
        Optional<Pick> inLine = s.best(candidates, bootNow, v -> v.major() == now.major(), fixedAt);
        String prerequisite = inLine.map(p -> s.add(bootGroup(s, p, bootNow, Step.IN_LINE, null)).id()).orElse(null);
        String reached = inLine.map(Pick::version).orElse(bootNow);
        overrides(s, reached, prerequisite);
        for (long major : laterMajors(candidates, now)) {
            Optional<Pick> step = s.best(candidates, bootNow, v -> v.major() == major, fixedAt);
            if (step.isPresent()) {
                prerequisite = s.add(bootGroup(s, step.get(), reached, Step.NEXT_MAJOR, prerequisite)).id();
                reached = step.get().version();
                overrides(s, step.get().version(), prerequisite);
            }
        }
        s.bootManaged = boot.managedVersions(reached);
        s.bootReached = reached;
    }

    /**
     * The team decided where Spring Boot ends up: one change from today's version straight to that release (2.7.2 →
     * 4.2.0), fixing everything that release fixes, then patches on top of it. Teams migrate to the destination,
     * they do not ship every intermediate release - and the compatibility of that one jump is what must be proven.
     */
    private void directBoot(Session s, List<String> candidates, String bootNow, ArtifactVersion now,
                            Function<String, Set<Long>> fixedAt) {
        // The destination is the release the step-by-step path would end on (the best one within the decisions).
        List<Pick> path = new ArrayList<>();
        s.best(candidates, bootNow, v -> v.major() == now.major(), fixedAt).ifPresent(path::add);
        for (long major : laterMajors(candidates, now)) {
            s.best(candidates, bootNow, v -> v.major() == major, fixedAt).ifPresent(path::add);
        }
        path.forEach(p -> s.assigned.removeAll(p.fixed()));
        String reached = bootNow;
        String id = null;
        if (!path.isEmpty()) {
            String destination = path.getLast().version();
            Step step = ArtifactVersion.of(destination).major() == now.major() ? Step.IN_LINE : Step.NEXT_MAJOR;
            Optional<Pick> pick = s.best(List.of(destination), bootNow, v -> true, fixedAt);
            if (pick.isPresent()) {
                id = s.add(bootGroup(s, pick.get(), bootNow, step, null)).id();
                reached = destination;
            }
        }
        overrides(s, reached, id);
        s.bootManaged = boot.managedVersions(reached);
        s.bootReached = reached;
    }

    /**
     * On a Boot release, a vulnerable Boot-managed library can be overridden - but only within the release line
     * that release ships (a patch upgrade). Anything bigger is left to the next Boot major.
     */
    private void overrides(Session s, String base, String prerequisite) {
        Map<String, String> managed = boot.managedVersions(base);
        if (managed.isEmpty()) {
            return;
        }
        Map<String, List<VulnerableDependency>> byTrain = new LinkedHashMap<>();
        s.deps.stream()
                .filter(d -> !s.open(d).isEmpty() && managed.containsKey(d.key()) && !isBoot(d.pkg().namespace()))
                .forEach(d -> byTrain.computeIfAbsent(s.trainKey(d), k -> new ArrayList<>()).add(d));
        byTrain.forEach((key, managedMembers) -> {
            // Siblings of the same train that Boot does not list still move with the shared version property.
            List<VulnerableDependency> members = s.deps.stream()
                    .filter(d -> !s.open(d).isEmpty() && s.trainKey(d).equals(key)).toList();
            ArtifactVersion shipped = managedMembers.stream().map(d -> ArtifactVersion.of(managed.get(d.key())))
                    .max(Comparator.naturalOrder()).orElseThrow();
            List<VulnerableIssue> issues = members.stream().flatMap(d -> s.open(d).stream()).filter(VulnerableIssue::hasOwnFix).toList();
            ReleaseTrain train = s.trains.get(members.getFirst().key());
            // A Boot property drives a BOM import: a version that is not published breaks the whole build.
            String coordinate = train != null && train.bom() != null ? train.bom() : members.getFirst().key();
            List<String> keys = members.stream().map(VulnerableDependency::key).toList();
            List<String> published = ownCandidates(issues).stream()
                    .filter(v -> s.constraints.javaAllows(keys, v))
                    .filter(v -> versions.published(coordinate, display(v, members))).toList();
            s.best(published, shipped.raw(), v -> v.sameLine(shipped), ownFixes(s, members)).ifPresent(p -> {
                String name = train != null ? train.displayName() : members.getFirst().pkg().name();
                String version = display(p.version(), members);
                List<PlatformCaveats.Companion> companions = train == null || train.bootProperty() == null ? List.of()
                        : PlatformCaveats.companions(train.bootProperty(), version);
                String how = (train != null && train.bootProperty() != null ? train.howTo(version, true)
                        : "<dependencyManagement> " + members.getFirst().key() + ":" + version + "  (declared before the Spring Boot BOM)")
                        + companions.stream().map(c -> "\n" + c.property() + "=" + c.value() + "  (application properties)").reduce("", String::concat);
                List<String> notes = new ArrayList<>();
                companions.forEach(c -> notes.add(c.note()));
                notes.add("Drop the override when moving to a Spring Boot release that ships " + version + " or newer.");
                s.add(group(s, "BOOT_PROPERTY:" + key + ":" + version, Kind.BOOT_PROPERTY, Step.IN_LINE,
                        coordinate, shipped.raw(), version,
                        jars -> "Patch " + name + " to " + version + " on Spring Boot " + base + " (it ships " + shipped.raw() + ")",
                        how, members, p, d -> version, prerequisite, notes));
            });
        });
    }

    /** @param from the Boot version this step starts from: today's, or the previous step's target */
    private UpgradeGroup bootGroup(Session s, Pick pick, String from, Step step, String prerequisite) {
        Map<String, String> managed = boot.managedVersions(pick.version());
        List<Member> members = new ArrayList<>();
        Set<String> movedTrains = new LinkedHashSet<>();
        for (VulnerableDependency d : s.deps) {
            List<VulnerableIssue> fixed = d.issues().stream().filter(i -> pick.fixed().contains(i.issueId())).toList();
            if (!fixed.isEmpty()) {
                members.add(new Member(d.key(), d.installedVersion(), bootVersionOf(d, pick.version(), managed),
                        d.direct(), via(fixed), counts(fixed)));
                ReleaseTrain t = s.trains.get(d.key());
                if (t != null && !t.id().equals(ReleaseTrainCatalog.SPRING_BOOT)) {
                    movedTrains.add(t.displayName());
                }
            }
        }
        List<String> notes = new ArrayList<>();
        if (!movedTrains.isEmpty()) {
            notes.add("Brings newer " + String.join(", ", movedTrains) + " with it - Boot manages their versions.");
        }
        notes.add("Remove explicit <version> tags on Boot-managed dependencies so the BOM can align them.");
        if (s.deps.stream().anyMatch(d -> d.pkg().namespace().equals("io.undertow"))) {
            String blocked = PlatformCaveats.unsupportedServer("undertow", managed);
            if (blocked != null) {
                notes.addFirst(blocked);
            }
        }
        String action = (step == Step.IN_LINE ? "Upgrade Spring Boot to " : "Migrate to Spring Boot ") + pick.version()
                + " - fixes " + jars(members.size()) + " in one change";
        return finish(new UpgradeGroup("SPRING_BOOT:" + pick.version(), Kind.SPRING_BOOT, step,
                "org.springframework.boot:spring-boot-dependencies", from, pick.version(), action,
                "<parent> org.springframework.boot:spring-boot-starter-parent:" + pick.version()
                        + "  (or import spring-boot-dependencies:" + pick.version() + " in <dependencyManagement>)",
                members, counts(s.issuesOf(pick.fixed())), prerequisite, null, false, notes, sorted(pick.fixed())));
    }

    private static String bootVersionOf(VulnerableDependency d, String release, Map<String, String> managed) {
        return isBoot(d.pkg().namespace()) ? release : managed.get(d.key());
    }

    // --------------------------------------------------------------------------- release trains / direct jars

    /**
     * Trains (and standalone jars) the repository declares itself, plus trains that pull vulnerable transitive
     * jars in: one shared version fixes the train's own jars and, through it, what its members bring along.
     */
    private void trainLayer(Session s) {
        Map<String, List<VulnerableDependency>> keys = new LinkedHashMap<>(s.openByTrain());
        Map<String, ReleaseTrain> parentTrains = new LinkedHashMap<>();
        for (VulnerableIssue i : s.openIssues()) {
            if (i.hasParentFix()) {
                ReleaseTrainCatalog.known(PackageCoordinate.parse(i.introducedThrough(), PackageCoordinate.MAVEN))
                        .filter(t -> !t.id().equals(ReleaseTrainCatalog.SPRING_BOOT) || boot == PlatformBom.NONE)
                        .ifPresent(t -> {
                            parentTrains.put(t.id(), t);
                            keys.putIfAbsent(t.id(), List.of());
                        });
            }
        }
        boolean usesBoot = currentBoot(s).isPresent();
        keys.forEach((key, members) -> {
            if (usesBoot && ownedByBootDecision(key, members)) {
                return; // Spring Boot itself only moves with the Spring Boot decision (planner step 2)
            }
            if (s.cloudOwned && (isCloud(key) || members.stream().anyMatch(d -> isCloud(d.key())))) {
                return; // Spring Cloud moves as one release train, with Spring Boot
            }
            ReleaseTrain train = members.isEmpty() ? parentTrains.get(key) : s.trains.get(members.getFirst().key());
            List<VulnerableIssue> via = train == null ? List.of() : s.openIssues().stream()
                    .filter(i -> i.hasParentFix() && train.contains(PackageCoordinate.parse(i.introducedThrough(), PackageCoordinate.MAVEN)))
                    .toList();
            if (members.stream().noneMatch(VulnerableDependency::direct) && via.isEmpty()) {
                return; // transitive-only: fixed through the parent that pulls it in
            }
            steps(s, key, members, via, train, train != null ? Kind.RELEASE_TRAIN : Kind.DIRECT);
        });
    }

    private void steps(Session s, String key, List<VulnerableDependency> members, List<VulnerableIssue> via,
                       ReleaseTrain train, Kind kind) {
        String current = Stream.concat(members.stream().map(VulnerableDependency::installedVersion),
                        via.stream().map(VulnerableIssue::introducedThroughVersion).filter(Objects::nonNull))
                .max(Comparator.comparing(ArtifactVersion::of)).orElseThrow();
        Set<String> memberKeys = new HashSet<>();
        members.forEach(d -> memberKeys.add(d.key()));
        String lead = train != null && train.bom() != null ? train.bom()
                : members.isEmpty() ? train.groupIds().getFirst() : members.getFirst().key();
        String name = train != null ? train.displayName() : members.getFirst().pkg().name();

        Function<String, Set<Long>> fixedAt = v -> {
            Set<Long> out = new HashSet<>(ownFixes(s, members).apply(v));
            via.stream().filter(i -> s.isOpen(i) && FixCoverage.fixedByParentAt(i, v)).forEach(i -> out.add(i.issueId()));
            return out;
        };
        List<String> candidates = new ArrayList<>(ownCandidates(members.stream().flatMap(d -> s.open(d).stream())
                .filter(VulnerableIssue::hasOwnFix).toList()));
        via.forEach(i -> candidates.add(i.parentFixVersion()));

        List<String> coordinates = new ArrayList<>(memberKeys);
        coordinates.add(lead);
        Predicate<ArtifactVersion> allowed = v -> s.constraints.javaAllows(coordinates, v.raw())
                && members.stream().allMatch(d -> s.fitsBoot(d.key(), d.pkg(), d.installedVersion(), v))
                && publishedFor(train, members, v.raw());

        String prerequisite = null;
        String reached = current;
        for (Pick pick : s.path(candidates, current, allowed, fixedAt)) {
            Step step = ArtifactVersion.of(pick.version()).major() == ArtifactVersion.of(current).major() ? Step.IN_LINE : Step.NEXT_MAJOR;
            List<VulnerableDependency> touched = s.deps.stream()
                    .filter(d -> d.issues().stream().anyMatch(i -> pick.fixed().contains(i.issueId()))).toList();
            String version = spelled(train, members, pick.version(), members.isEmpty() ? touched : members);
            String action;
            String how;
            if (kind == Kind.VERSION_PIN) {
                action = "Pin " + name + " to " + version + " - no release of " + artifactOf(viaOf(members)) + " brings a fixed version yet";
                how = train != null && train.bom() != null ? train.howTo(version, false)
                        : "<dependencyManagement> " + members.getFirst().key() + ":" + version;
            } else {
                action = (step == Step.IN_LINE ? "Upgrade " : "Move ") + name + " to " + version;
                how = train != null ? train.howTo(version, false) : "<dependency> " + members.getFirst().key() + ":" + version;
            }
            String headline = action;
            List<String> notes = new ArrayList<>(notesFor(members, version, !via.isEmpty()));
            List<String> offLine = s.offBootLine(members, version);
            if (!offLine.isEmpty()) {
                notes.addFirst("Leaves the line Spring Boot ships (" + String.join(", ", offLine)
                        + "): Spring did not test this combination - prove it with the repository's own build and tests.");
            }
            UpgradeGroup g = s.add(group(s, kind + ":" + key + ":" + version, kind, step, lead, reached, version,
                    jars -> jars > 1 ? headline + " - fixes " + jars(jars) + " together" : headline,
                    how, touched, pick, d -> memberKeys.contains(d.key()) ? version : null, prerequisite, notes));
            prerequisite = g.id();
            reached = version;
        }
    }

    // ------------------------------------------------------------------------------------------- parent upgrades

    private void parentLayer(Session s) {
        Map<String, List<VulnerableIssue>> byParent = new LinkedHashMap<>();
        s.openIssues().stream().filter(VulnerableIssue::hasParentFix)
                .forEach(i -> byParent.computeIfAbsent(i.introducedThrough(), k -> new ArrayList<>()).add(i));
        boolean usesBoot = currentBoot(s).isPresent();
        byParent.forEach((parent, issues) -> {
            if (usesBoot && isBoot(parent)) {
                return; // a Boot starter moves with Spring Boot, never on its own
            }
            if (s.cloudOwned && isCloud(parent)) {
                return; // a Spring Cloud starter moves with the Spring Cloud release train
            }
            PackageCoordinate parentPkg = PackageCoordinate.parse(parent, PackageCoordinate.MAVEN);
            Predicate<ArtifactVersion> allowed = v -> s.constraints.javaAllows(List.of(parent), v.raw())
                    && s.fitsBoot(parent, parentPkg, null, v)
                    && versions.resolve(parent, v.raw()).isPresent();
            String current = issues.stream().map(VulnerableIssue::introducedThroughVersion).filter(Objects::nonNull)
                    .max(Comparator.comparing(ArtifactVersion::of)).orElse("0");
            Function<String, Set<Long>> fixedAt = v -> {
                Set<Long> out = new HashSet<>();
                issues.stream().filter(i -> s.isOpen(i) && FixCoverage.fixedByParentAt(i, v)).forEach(i -> out.add(i.issueId()));
                return out;
            };
            String prerequisite = null;
            String reached = current;
            for (Pick pick : s.path(issues.stream().map(VulnerableIssue::parentFixVersion).distinct().toList(), current, allowed, fixedAt)) {
                Step step = ArtifactVersion.of(pick.version()).major() == ArtifactVersion.of(current).major() ? Step.IN_LINE : Step.NEXT_MAJOR;
                List<VulnerableDependency> fixedDeps = s.deps.stream()
                        .filter(d -> d.issues().stream().anyMatch(i -> pick.fixed().contains(i.issueId()))).toList();
                String v = versions.resolve(parent, pick.version()).orElse(pick.version());
                UpgradeGroup g = s.add(group(s, "PARENT:" + parent + ":" + v, Kind.PARENT_UPGRADE, step, parent, reached, v,
                        jars -> "Upgrade " + artifactOf(parent) + " to " + v + " - brings fixed versions of " + jars(jars) + " it pulls in",
                        "<dependency> " + parent + ":" + v + "  (where it is declared)", fixedDeps, pick, d -> null,
                        prerequisite, List.of("Fixes the vulnerable jars at the source: no transitive version is overridden.")));
                prerequisite = g.id();
                reached = v;
            }
        });
    }

    // ---------------------------------------------------------------------------------------------- Spring Cloud

    /**
     * Spring Cloud is one release train built against one Spring Boot line: Eureka, Config, OpenFeign, Gateway...
     * move together, to the release made for the Spring Boot version the plan ends on (Boot 3.5 -> 2025.0.x,
     * Boot 4.2 -> 2026.0.x). Upgrading one starter on its own gives versions made for another Boot.
     */
    private void cloudLayer(Session s) {
        if (s.bootReached == null) {
            return;
        }
        boolean usesCloud = s.deps.stream().anyMatch(d -> isCloud(d.key())
                || d.issues().stream().anyMatch(i -> isCloud(i.introducedThrough())));
        if (!usesCloud || !cloud.known()) {
            return; // unknown release data: the older per-starter behaviour stays
        }
        s.cloudOwned = true;
        Optional<SpringCloudReleases.Release> found = cloud.forBoot(s.bootReached);
        if (found.isEmpty()) {
            s.cloudAdvice = "No Spring Cloud release is built for Spring Boot " + s.bootReached
                    + ": fixed only with a Spring Boot version Spring Cloud supports (step 2).";
            return;
        }
        SpringCloudReleases.Release r = found.get();
        s.cloudAdvice = "Spring Cloud " + r.version() + " (the release for Spring Boot " + r.bootVersion()
                + ") still ships this version: fixed only by a newer Spring Boot and Spring Cloud.";
        Set<Long> fixed = new HashSet<>();
        for (VulnerableDependency d : s.deps) {
            for (VulnerableIssue i : s.open(d)) {
                if (isCloud(d.key()) && i.hasOwnFix()) {
                    String v = r.managed().get(d.key());
                    if (v != null && FixCoverage.fixedAt(i, v)) {
                        fixed.add(i.issueId());
                    }
                } else if (i.hasParentFix() && isCloud(i.introducedThrough())) {
                    String v = r.managed().get(i.introducedThrough());
                    if (v != null && FixCoverage.fixedByParentAt(i, v)) {
                        fixed.add(i.issueId());
                    }
                }
            }
        }
        String bootGroup = s.groups.stream().filter(g -> g.kind() == Kind.SPRING_BOOT).map(UpgradeGroup::id)
                .reduce((a, b) -> b).orElse(null);
        String companion = "This repository uses Spring Cloud: move it to " + r.version()
                + " in the same change (the Spring Cloud release built for Spring Boot " + r.bootVersion() + ").";
        if (bootGroup != null) {
            s.addNote(bootGroup, companion);
        }
        if (fixed.isEmpty()) {
            return;
        }
        s.assigned.addAll(fixed);
        Pick pick = new Pick(r.version(), fixed, 0);
        List<VulnerableDependency> touched = s.deps.stream()
                .filter(d -> d.issues().stream().anyMatch(i -> fixed.contains(i.issueId()))).toList();
        String from = s.deps.stream().filter(d -> isCloud(d.key())).map(VulnerableDependency::installedVersion)
                .findFirst().orElseGet(() -> s.deps.stream().flatMap(d -> d.issues().stream())
                        .filter(i -> isCloud(i.introducedThrough())).map(VulnerableIssue::introducedThroughVersion)
                        .filter(Objects::nonNull).findFirst().orElse("today"));
        List<String> notes = new ArrayList<>();
        notes.add("Spring Cloud " + r.version() + " is built and tested with Spring Boot " + r.bootVersion()
                + ". Every Spring Cloud starter takes its version from this one setting - remove the starters' own <version> tags.");
        s.add(group(s, "SPRING_CLOUD:" + r.version(), Kind.RELEASE_TRAIN, Step.NEXT_MAJOR, CLOUD_BOM, from, r.version(),
                jars -> "Move Spring Cloud to " + r.version() + " - the release for Spring Boot " + r.bootVersion(),
                "<spring-cloud.version>" + r.version() + "</spring-cloud.version>  (import org.springframework.cloud:spring-cloud-dependencies)",
                touched, pick, d -> r.managed().get(d.key()), bootGroup, notes));
    }

    private static boolean isCloud(String coordinate) {
        return coordinate != null && (coordinate.equals(CLOUD_GROUP) || coordinate.startsWith(CLOUD_GROUP + ":"));
    }

    // ------------------------------------------------------------------------------------- one row per library

    /**
     * One library, one version: the layers can each reach the same jar (an upgrade of a library you declare and an
     * upgrade of it as the parent of other jars; a Boot-property patch and a pin of the same jar; a step on the
     * current line and a later major). Changes that set the same jar are merged into the one with the highest
     * version, which fixes everything the lower ones fix - "fixed in" means that version and later.
     * Spring Boot and Spring Cloud steps are never merged away.
     */
    private void consolidate(Session s) {
        List<UpgradeGroup> gs = s.groups;
        int n = gs.size();
        int[] root = new int[n];
        for (int i = 0; i < n; i++) {
            root[i] = i;
        }
        Map<String, Integer> owner = new HashMap<>();
        for (int i = 0; i < n; i++) {
            UpgradeGroup g = gs.get(i);
            if (g.kind() == Kind.SPRING_BOOT || g.id().startsWith("SPRING_CLOUD:")) {
                continue;
            }
            for (String c : targets(g)) {
                Integer j = owner.putIfAbsent(c, i);
                if (j != null) {
                    union(root, i, j);
                }
            }
        }
        Map<Integer, List<Integer>> components = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            components.computeIfAbsent(find(root, i), k -> new ArrayList<>()).add(i);
        }
        Map<String, String> replacedBy = new HashMap<>();
        Map<Integer, UpgradeGroup> merged = new HashMap<>();
        for (List<Integer> c : components.values()) {
            if (c.size() < 2) {
                continue;
            }
            int win = c.stream().max(Comparator.comparing((Integer i) -> ArtifactVersion.of(gs.get(i).toVersion()))
                    .thenComparingInt(i -> gs.get(i).fixes().weightedScore())).orElseThrow();
            UpgradeGroup w = gs.get(win);
            Set<Long> ids = new LinkedHashSet<>();
            Map<String, Member> members = new LinkedHashMap<>();
            List<String> notes = new ArrayList<>(w.notes());
            List<String> replaced = new ArrayList<>();
            for (int i : c) {
                UpgradeGroup g = gs.get(i);
                ids.addAll(g.issueIds());
                for (Member m : g.members()) {
                    members.merge(m.packageName(), m, (a, b) -> a.toVersion() == null ? b : b.toVersion() == null ? a
                            : ArtifactVersion.of(b.toVersion()).isNewerThan(ArtifactVersion.of(a.toVersion())) ? b : a);
                }
                if (i != win) {
                    replacedBy.put(g.id(), w.id());
                    replaced.add(g.action().split(" - ")[0]);
                }
            }
            if (!replaced.isEmpty()) {
                notes.add("One change for this library: it also covers " + String.join("; ", replaced)
                        + " - a lower version fixes less, two versions of one jar cannot both apply.");
            }
            // From today's version: a chain (current line, then a later major) becomes one change.
            String from = c.stream().map(i -> gs.get(i).fromVersion()).filter(v -> v != null && !v.isEmpty() && Character.isDigit(v.charAt(0)))
                    .min(Comparator.comparing(ArtifactVersion::of)).orElse(w.fromVersion());
            Step step = ArtifactVersion.of(from).major() == ArtifactVersion.of(w.toVersion()).major() ? Step.IN_LINE : Step.NEXT_MAJOR;
            merged.put(win, finish(new UpgradeGroup(w.id(), w.kind(), step, w.lead(), from, w.toVersion(), w.action(),
                    w.how(), List.copyOf(members.values()), counts(s.issuesOf(ids)), w.prerequisite(), null, w.jakarta(),
                    notes, ids.stream().sorted().toList())));
        }
        if (replacedBy.isEmpty()) {
            return;
        }
        List<UpgradeGroup> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            UpgradeGroup g = merged.getOrDefault(i, gs.get(i));
            if (replacedBy.containsKey(g.id())) {
                continue;
            }
            String pre = g.prerequisite();
            while (pre != null && replacedBy.containsKey(pre)) {
                pre = replacedBy.get(pre);
            }
            if (pre != null && pre.equals(g.id())) {
                pre = null;
            }
            out.add(Objects.equals(pre, g.prerequisite()) ? g : new UpgradeGroup(g.id(), g.kind(), g.step(), g.lead(), g.fromVersion(),
                    g.toVersion(), g.action(), g.how(), g.members(), g.fixes(), pre, g.requiredJava(), g.jakarta(), g.notes(), g.issueIds()));
        }
        gs.clear();
        gs.addAll(out);
    }

    /** The jars a change sets a version for: what you declare (upgrades) or what you override (patches, pins). */
    private static Set<String> targets(UpgradeGroup g) {
        Set<String> out = new LinkedHashSet<>();
        if (g.kind() == Kind.DIRECT || g.kind() == Kind.PARENT_UPGRADE || g.kind() == Kind.RELEASE_TRAIN) {
            out.add(g.lead());
        }
        if (g.kind() != Kind.PARENT_UPGRADE) {
            g.members().stream().filter(m -> m.toVersion() != null).forEach(m -> out.add(m.packageName()));
        }
        return out;
    }

    private static int find(int[] root, int i) {
        while (root[i] != i) {
            root[i] = root[root[i]];
            i = root[i];
        }
        return i;
    }

    private static void union(int[] root, int a, int b) {
        root[find(root, a)] = find(root, b);
    }

    // ---------------------------------------------------------------------------------------------- version pins

    private void pinLayer(Session s) {
        boolean usesBoot = currentBoot(s).isPresent();
        s.openByTrain().forEach((key, members) -> {
            if (!(usesBoot && ownedByBootDecision(key, members)) && !(s.cloudOwned && members.stream().anyMatch(d -> isCloud(d.key())))) {
                steps(s, key, members, List.of(), s.trains.get(members.getFirst().key()), Kind.VERSION_PIN);
            }
        });
    }

    /**
     * Spring Boot's own jars: in a Boot repository they move only when the team moves Spring Boot. Offering
     * "Upgrade Spring Boot to 4.2.0" as a library change after the team chose to stay on 4.0.2 would undo the decision.
     */
    private static boolean ownedByBootDecision(String key, List<VulnerableDependency> members) {
        return ReleaseTrainCatalog.SPRING_BOOT.equals(key) || members.stream().anyMatch(d -> isBoot(d.pkg().namespace()));
    }

    // ---------------------------------------------------------------------------------------------------- helpers

    private UpgradeGroup group(Session s, String id, Kind kind, Step step, String lead, String from, String to,
                               IntFunction<String> action, String how, List<VulnerableDependency> deps, Pick pick,
                               Function<VulnerableDependency, String> memberTarget, String prerequisite, List<String> notes) {
        List<Member> out = new ArrayList<>();
        for (VulnerableDependency d : deps) {
            List<VulnerableIssue> fixed = d.issues().stream().filter(i -> pick.fixed().contains(i.issueId())).toList();
            if (!fixed.isEmpty()) {
                String target = memberTarget.apply(d);
                out.add(new Member(d.key(), d.installedVersion(), target == null ? null : display(target, List.of(d)),
                        d.direct(), via(fixed), counts(fixed)));
            }
        }
        return finish(new UpgradeGroup(id, kind, step, lead, from, to, action.apply(out.size()), how, out,
                counts(s.issuesOf(pick.fixed())), prerequisite, null, false, notes, sorted(pick.fixed())));
    }

    /** Fills in the Java release and jakarta facts implied by the target versions. */
    private static UpgradeGroup finish(UpgradeGroup g) {
        List<Member> changes = new ArrayList<>(g.members());
        changes.add(new Member(g.lead(), g.fromVersion(), g.toVersion(), true, null, SeverityCounts.ZERO));
        OptionalInt java = changes.stream().filter(m -> m.toVersion() != null)
                .map(m -> JavaBaselines.requiredJava(PackageCoordinate.parse(m.packageName(), PackageCoordinate.MAVEN), m.toVersion()))
                .filter(OptionalInt::isPresent).mapToInt(OptionalInt::getAsInt).max();
        boolean jakarta = changes.stream().anyMatch(m -> JavaBaselines.crossesJakarta(
                PackageCoordinate.parse(m.packageName(), PackageCoordinate.MAVEN), m.fromVersion(), m.toVersion()));
        return new UpgradeGroup(g.id(), g.kind(), g.step(), g.lead(), g.fromVersion(), g.toVersion(), g.action(), g.how(),
                g.members(), g.fixes(), g.prerequisite(), java.isPresent() ? java.getAsInt() : null, jakarta, g.notes(), g.issueIds());
    }

    private static Function<String, Set<Long>> ownFixes(Session s, List<VulnerableDependency> members) {
        return v -> {
            Set<Long> out = new HashSet<>();
            for (VulnerableDependency d : members) {
                for (VulnerableIssue i : s.open(d)) {
                    if (i.hasOwnFix() && FixCoverage.fixedAt(i, v)) {
                        out.add(i.issueId());
                    }
                }
            }
            return out;
        };
    }

    private static List<String> ownCandidates(Collection<VulnerableIssue> issues) {
        Set<String> out = new LinkedHashSet<>();
        for (VulnerableIssue i : issues) {
            out.addAll(i.fixedVersions());
            if (i.recommendedVersion() != null && !i.recommendedVersion().isBlank()) {
                out.add(i.recommendedVersion().trim());
            }
        }
        return List.copyOf(out);
    }

    private static List<Long> laterMajors(Collection<String> candidates, ArtifactVersion now) {
        return candidates.stream().map(ArtifactVersion::of)
                .filter(v -> !v.isPreRelease() && v.major() > now.major())
                .map(ArtifactVersion::major).distinct().sorted().toList();
    }

    private static List<String> notesFor(List<VulnerableDependency> members, String version, boolean bringsTransitive) {
        List<String> notes = new ArrayList<>();
        ArtifactVersion v = ArtifactVersion.of(version);
        for (VulnerableDependency d : members) {
            if (d.pkg().namespace().equals("org.bouncycastle") && d.pkg().name().endsWith("-jdk15on")
                    && v.compareTo(ArtifactVersion.of("1.71")) >= 0) {
                notes.add(d.pkg().name() + " ends at 1.70: switch to " + d.pkg().name().replace("-jdk15on", "-jdk18on") + " " + version + ".");
            }
        }
        if (members.stream().anyMatch(d -> !d.direct())) {
            notes.add("Transitive members follow once the shared version is set via the BOM or <dependencyManagement>.");
        }
        if (bringsTransitive) {
            notes.add("Also brings fixed versions of transitive jars its members pull in.");
        }
        return notes;
    }

    /**
     * Every jar the step sets is published at this version (in some spelling). A BOM-driven train only needs its
     * BOM; a version property sets each member's own version. Snyk lists fix versions that are not on Maven Central
     * (extended-support builds, renamed artifacts, forks): suggesting one breaks the build.
     */
    private boolean publishedFor(ReleaseTrain train, List<VulnerableDependency> members, String version) {
        if (train != null && train.bom() != null) {
            return versions.resolve(train.bom(), display(version, members)).isPresent() || versions.resolve(train.bom(), version).isPresent();
        }
        return members.stream().allMatch(d -> versions.resolve(d.key(), display(version, List.of(d))).isPresent()
                || versions.resolve(d.key(), version).isPresent());
    }

    /** The version as Maven Central spells it for this step ("4.1.118" from Snyk is published as "4.1.118.Final"). */
    private String spelled(ReleaseTrain train, List<VulnerableDependency> members, String version, List<VulnerableDependency> context) {
        String styled = display(version, context);
        String coordinate = train != null && train.bom() != null ? train.bom() : members.isEmpty() ? null : members.getFirst().key();
        if (coordinate == null) {
            return styled;
        }
        return versions.resolve(coordinate, styled).or(() -> versions.resolve(coordinate, version)).orElse(styled);
    }

    /** Keep the version style the repository already uses: Netty's ".Final", Guava's "-jre" / "-android". */
    private static String display(String version, List<VulnerableDependency> members) {
        if (members.isEmpty()) {
            return version;
        }
        String installed = members.getFirst().installedVersion();
        if (members.stream().allMatch(d -> d.installedVersion().toLowerCase(Locale.ROOT).endsWith(".final"))
                && version.matches("[0-9.]+")) {
            return version + ".Final";
        }
        Matcher flavour = FLAVOUR.matcher(installed);
        if (flavour.matches() && version.matches("[0-9.]+")) {
            return version + flavour.group(1);
        }
        return version;
    }

    private static String artifactOf(String coordinate) {
        return coordinate.substring(coordinate.indexOf(':') + 1);
    }

    private static String jars(int n) {
        return n + " jar" + (n == 1 ? "" : "s");
    }

    private static String via(List<VulnerableIssue> issues) {
        return issues.stream().map(VulnerableIssue::introducedThrough).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private static String viaOf(List<VulnerableDependency> members) {
        return members.stream().flatMap(d -> d.issues().stream()).map(VulnerableIssue::introducedThrough)
                .filter(Objects::nonNull).findFirst().orElse("its parent");
    }

    private static boolean isBoot(String coordinateOrGroup) {
        return coordinateOrGroup != null && (coordinateOrGroup.equals(ReleaseTrainCatalog.SPRING_BOOT_GROUP)
                || coordinateOrGroup.startsWith(ReleaseTrainCatalog.SPRING_BOOT_GROUP + ":"));
    }

    private static List<Long> sorted(Set<Long> ids) {
        return ids.stream().sorted().toList();
    }

    private static SeverityCounts counts(Collection<VulnerableIssue> issues) {
        return SeverityCounts.of(issues.stream().map(VulnerableIssue::severity).toList());
    }

    private record Pick(String version, Set<Long> fixed, int value) {
    }

    /** Mutable state of one grouping run: which issues are already assigned to a solution. */
    private static final class Session {

        final List<VulnerableDependency> deps;
        final Map<String, ReleaseTrain> trains;
        final Map<Long, VulnerableIssue> byId = new HashMap<>();
        final Set<Long> assigned = new HashSet<>();
        final List<UpgradeGroup> groups = new ArrayList<>();
        final Constraints constraints;
        /** What the Boot release the plan ends on manages; empty when the repository does not use Boot. */
        Map<String, String> bootManaged = Map.of();
        /** The Spring Boot version the plan ends on (today's when staying); null without Boot. */
        String bootReached;
        /** Spring Cloud is handled as one release train: no other layer moves a Spring Cloud jar. */
        boolean cloudOwned;
        /** Why Spring Cloud jars left open stay open. */
        String cloudAdvice;

        void addNote(String groupId, String note) {
            for (int i = 0; i < groups.size(); i++) {
                UpgradeGroup g = groups.get(i);
                if (g.id().equals(groupId)) {
                    List<String> notes = new ArrayList<>(g.notes());
                    notes.add(note);
                    groups.set(i, new UpgradeGroup(g.id(), g.kind(), g.step(), g.lead(), g.fromVersion(), g.toVersion(), g.action(),
                            g.how(), g.members(), g.fixes(), g.prerequisite(), g.requiredJava(), g.jakarta(), notes, g.issueIds()));
                }
            }
        }

        Session(List<VulnerableDependency> deps, Constraints constraints) {
            this.constraints = Objects.requireNonNull(constraints);
            this.deps = List.copyOf(deps);
            this.trains = ReleaseTrainCatalog.assign(deps);
            deps.forEach(d -> d.issues().forEach(i -> byId.put(i.issueId(), i)));
        }

        List<VulnerableIssue> open(VulnerableDependency d) {
            return d.issues().stream().filter(this::isOpen).toList();
        }

        List<VulnerableIssue> openIssues() {
            return deps.stream().flatMap(d -> open(d).stream()).toList();
        }

        boolean isOpen(VulnerableIssue i) {
            return i.fixable() && !assigned.contains(i.issueId());
        }

        List<VulnerableIssue> issuesOf(Set<Long> ids) {
            return ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        }

        String trainKey(VulnerableDependency d) {
            ReleaseTrain t = trains.get(d.key());
            return t != null ? t.id() : d.key();
        }

        /** Dependencies with open issues fixable on the jar itself, grouped by train (or by themselves). */
        Map<String, List<VulnerableDependency>> openByTrain() {
            Map<String, List<VulnerableDependency>> out = new LinkedHashMap<>();
            deps.stream().filter(d -> d.issues().stream().anyMatch(i -> isOpen(i) && i.hasOwnFix()))
                    .forEach(d -> out.computeIfAbsent(trainKey(d), k -> new ArrayList<>()).add(d));
            return out;
        }

        UpgradeGroup add(UpgradeGroup g) {
            groups.add(g);
            return g;
        }

        /**
         * The current line first, then a single jump to the later major that fixes the most of what the line
         * cannot. (Only Spring Boot is walked major by major - see the Boot layer.)
         */
        List<Pick> path(Collection<String> candidates, String current, Predicate<ArtifactVersion> allowed,
                        Function<String, Set<Long>> fixedAt) {
            ArtifactVersion now = ArtifactVersion.of(current);
            List<Pick> out = new ArrayList<>();
            best(candidates, current, allowed.and(v -> v.major() == now.major()), fixedAt).ifPresent(out::add);
            best(candidates, current, allowed.and(v -> v.major() > now.major()), fixedAt).ifPresent(out::add);
            return out;
        }

        /**
         * A library Spring Boot manages may leave the version Boot ships only within the same major and without
         * crossing javax to jakarta: Spring Framework 6 or Tomcat 10 under Spring Boot 2 does not start.
         */
        boolean fitsBoot(String key, PackageCoordinate pkg, String installed, ArtifactVersion v) {
            String shipped = bootManaged.get(key);
            if (shipped == null) {
                return true;
            }
            ArtifactVersion s = ArtifactVersion.of(shipped);
            if (pkg.namespace().equals("ch.qos.logback") && s.compareLine(ArtifactVersion.of("1.3")) < 0
                    && v.compareLine(ArtifactVersion.of("1.3")) >= 0) {
                return false; // Logback 1.3+ needs SLF4J 2, which Spring Boot 2 does not support
            }
            return v.major() == s.major() && !JavaBaselines.crossesJakarta(pkg, installed == null ? shipped : installed, v.raw());
        }

        /** Spring Boot-managed members this version moves off the line the Boot release ships. */
        List<String> offBootLine(List<VulnerableDependency> members, String version) {
            ArtifactVersion v = ArtifactVersion.of(version);
            return members.stream().map(VulnerableDependency::key).distinct()
                    .filter(k -> bootManaged.containsKey(k) && !ArtifactVersion.of(bootManaged.get(k)).sameLine(v))
                    .map(k -> k.substring(k.indexOf(':') + 1) + " " + bootManaged.get(k))
                    .toList();
        }

        /**
         * The candidate newer than {@code current} (and accepted by {@code line}) that removes the most weighted
         * risk not yet assigned; ties go to the lowest version. Marks the chosen issues as assigned.
         */
        Optional<Pick> best(Collection<String> candidates, String current, Predicate<ArtifactVersion> line,
                            Function<String, Set<Long>> fixedAt) {
            ArtifactVersion now = ArtifactVersion.of(current);
            Pick best = null;
            for (ArtifactVersion v : candidates.stream().filter(Objects::nonNull).distinct().map(ArtifactVersion::of)
                    .filter(v -> v.isNewerThan(now) && !v.isPreRelease() && line.test(v))
                    .sorted().toList()) {
                Set<Long> fixed = new HashSet<>(fixedAt.apply(v.raw()));
                fixed.removeIf(assigned::contains);
                int value = issuesOf(fixed).stream().mapToInt(i -> i.severity().weight()).sum();
                if (value > 0 && (best == null || value > best.value())) {
                    best = new Pick(v.raw(), fixed, value);
                }
            }
            if (best != null) {
                assigned.addAll(best.fixed());
            }
            return Optional.ofNullable(best);
        }

        List<Unfixed> unfixed() {
            List<Unfixed> out = new ArrayList<>();
            for (VulnerableDependency d : deps) {
                List<VulnerableIssue> left = d.issues().stream().filter(i -> !assigned.contains(i.issueId())).toList();
                if (!left.isEmpty()) {
                    out.add(new Unfixed(d.key(), d.installedVersion(), d.direct(), via(left), counts(left),
                            cloudOwned && (isCloud(d.key()) || isCloud(via(left))) ? cloudAdvice
                                    : isBoot(d.pkg().namespace())
                                    ? "Spring Boot's own jar: fixed only by moving Spring Boot further (step 2), or accept the risk until a Boot release you can take fixes it."
                                    : KnownReplacements.adviceFor(d.key())));
                }
            }
            out.sort(Comparator.comparingInt((Unfixed u) -> -u.open().weightedScore()));
            return out;
        }
    }
}
