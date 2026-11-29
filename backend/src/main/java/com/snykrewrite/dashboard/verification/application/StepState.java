package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.RepoFixPlan;
import com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Solution;
import com.snykrewrite.dashboard.upgrade.grouping.ReleaseTrain;
import com.snykrewrite.dashboard.upgrade.grouping.ReleaseTrainCatalog;
import com.snykrewrite.dashboard.upgrade.grouping.UpgradeGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the build stands once a step and everything it builds on have landed: the Spring Boot version, the Boot
 * version properties overridden, and the versions pinned in dependencyManagement. This is what a twin app or a
 * sandbox build has to reproduce.
 *
 * @param chain        the step's prerequisites first, the step last
 * @param bootVersion  Spring Boot version after the chain (today's when no step in it moves Boot), null for non-Boot repositories
 * @param bootMoved    whether a step in the chain changes the Boot version
 * @param properties   Boot version properties, e.g. {@code tomcat.version -> 10.1.61}
 * @param managed      {@code group:artifact -> version} pins for changes that have no Boot property
 */
public record StepState(Solution step, List<Solution> chain, String bootVersion, boolean bootMoved, Map<String, String> properties,
                        Map<String, String> managed) {

    public static StepState of(RepoFixPlan plan, String groupId) {
        Map<String, Solution> byId = new LinkedHashMap<>();
        plan.solutions().forEach(s -> byId.put(s.group().id(), s));
        Solution step = byId.get(groupId);
        if (step == null) {
            throw new ResourceNotFoundException("Step", groupId);
        }
        List<Solution> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Solution s = step; s != null && seen.add(s.group().id()); s = s.group().prerequisite() == null ? null : byId.get(s.group().prerequisite())) {
            chain.add(s);
        }
        Collections.reverse(chain);

        String boot = null;
        boolean moved = false;
        Map<String, String> properties = new LinkedHashMap<>();
        Map<String, String> managed = new LinkedHashMap<>();
        for (Solution s : chain) {
            UpgradeGroup g = s.group();
            switch (g.kind()) {
                case SPRING_BOOT -> {
                    boot = boot == null || ArtifactVersion.of(g.toVersion()).isNewerThan(ArtifactVersion.of(boot)) ? g.toVersion() : boot;
                    moved = true;
                }
                case BOOT_PROPERTY -> {
                    ReleaseTrain train = trainOf(g);
                    if (train != null && train.bootProperty() != null) {
                        properties.put(train.bootProperty(), g.toVersion());
                    } else {
                        g.members().stream().filter(m -> m.toVersion() != null).forEach(m -> managed.put(m.packageName(), m.toVersion()));
                    }
                }
                case PARENT_UPGRADE -> managed.put(g.lead(), g.toVersion());
                default -> g.members().stream().filter(m -> m.toVersion() != null).forEach(m -> managed.put(m.packageName(), m.toVersion()));
            }
        }
        // No Boot step in the chain: the step lands on the Boot version the repository already uses.
        return new StepState(step, List.copyOf(chain), boot != null ? boot : plan.bootVersion(), moved, properties, managed);
    }

    /** One line per change, for prompts and reports. */
    public List<String> describe() {
        List<String> out = new ArrayList<>();
        if (bootVersion != null) {
            out.add(bootMoved ? "Spring Boot parent -> " + bootVersion : "Spring Boot " + bootVersion + " (unchanged)");
        }
        properties.forEach((k, v) -> out.add("<" + k + ">" + v + "</" + k + ">"));
        managed.forEach((k, v) -> out.add(k + " -> " + v + " (dependencyManagement)"));
        return out;
    }

    private static ReleaseTrain trainOf(UpgradeGroup g) {
        String coordinate = g.members().isEmpty() ? g.lead() : g.members().getFirst().packageName();
        return ReleaseTrainCatalog.known(PackageCoordinate.parse(coordinate, PackageCoordinate.MAVEN)).orElse(null);
    }
}
