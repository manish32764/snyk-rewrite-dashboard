package com.snykrewrite.dashboard.shared.domain;

import java.util.Collection;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;

/**
 * Picks the least disruptive fixed version: the lowest fixed release above the installed version on the same
 * major line, otherwise the lowest fixed release above it on any line. Pre-releases are used only as a last resort.
 */
public final class FixVersionSelector {

    private FixVersionSelector() {
    }

    public static Optional<String> leastDisruptive(String installed, Collection<String> fixedVersions) {
        if (fixedVersions == null || fixedVersions.isEmpty()) {
            return Optional.empty();
        }
        ArtifactVersion current = installed == null || installed.isBlank() ? null : ArtifactVersion.of(installed);
        var candidates = fixedVersions.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(ArtifactVersion::of)
                .filter(v -> current == null || v.isNewerThan(current))
                .sorted()
                .toList();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        Comparator<ArtifactVersion> preferStable = Comparator.comparing(ArtifactVersion::isPreRelease);
        return candidates.stream()
                .filter(v -> current == null || v.major() == current.major())
                .min(preferStable.thenComparing(Comparator.naturalOrder()))
                .or(() -> candidates.stream().min(preferStable.thenComparing(Comparator.naturalOrder())))
                .map(ArtifactVersion::raw);
    }

    public static boolean isMajorJump(String from, String to) {
        if (from == null || to == null) {
            return false;
        }
        long a = ArtifactVersion.of(from).major();
        long b = ArtifactVersion.of(to).major();
        return a >= 0 && b >= 0 && a != b;
    }
}
