package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.util.Collection;
import java.util.List;

/**
 * The decisions a team has already taken that bound the fix plan: the Java release it will run on and how far it
 * moves Spring Boot. Every suggestion then fits those decisions - no Spring Framework 6 for a team staying on Java 8.
 *
 * @param maxJava          highest Java release the code will run on; null = no limit
 * @param bootTarget       newest Spring Boot release to move to; {@link #STAY} = keep the current version; null = no limit
 * @param interimOverrides also patch libraries on Boot releases passed on the way (a long migration); false = only
 *                         on the release the plan ends on
 */
public record Constraints(Integer maxJava, String bootTarget, boolean interimOverrides) {

    public static final String STAY = "current";
    public static final Constraints NONE = new Constraints(null, null, true);

    public boolean staysOnBoot() {
        return STAY.equals(bootTarget);
    }

    /** Whether the Boot release {@code version} is within the decisions. */
    boolean allowsBoot(String version) {
        if (staysOnBoot()) {
            return false;
        }
        if (bootTarget != null && ArtifactVersion.of(version).isNewerThan(ArtifactVersion.of(bootTarget))) {
            return false;
        }
        return javaAllows(List.of("org.springframework.boot:spring-boot"), version);
    }

    /** Whether every one of {@code coordinates} at {@code version} runs on {@link #maxJava}. */
    boolean javaAllows(Collection<String> coordinates, String version) {
        if (maxJava == null || version == null) {
            return true;
        }
        return coordinates.stream().allMatch(c -> JavaBaselines
                .requiredJava(PackageCoordinate.parse(c, PackageCoordinate.MAVEN), version).orElse(0) <= maxJava);
    }
}
