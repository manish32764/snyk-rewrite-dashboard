package com.snykrewrite.dashboard.compatibility.workspace;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The project's runtime classpath (direct + transitive jars).
 *
 * @param complete true when produced by the build tool itself; false for the POM-based approximation
 * @param method   how it was obtained, shown to users so they can judge confidence
 */
public record ResolvedClasspath(List<Entry> entries, boolean complete, String method, List<String> diagnostics) {

    public ResolvedClasspath {
        entries = List.copyOf(entries);
        diagnostics = List.copyOf(diagnostics);
    }

    public record Entry(PackageCoordinate pkg, String version, String scope, Path jar) {
    }

    public static ResolvedClasspath unavailable(String why) {
        return new ResolvedClasspath(List.of(), false, "unavailable", List.of(why));
    }

    public List<Entry> without(PackageCoordinate pkg) {
        return entries.stream().filter(e -> !e.pkg().equals(pkg)).toList();
    }

    /**
     * Version of {@code pkg} the project runs with. From Maven itself: the highest across modules (each module's
     * entry is already mediated). From the approximation: the first one met, mimicking Maven's nearest-wins.
     */
    public Optional<String> versionOf(PackageCoordinate pkg) {
        var versions = entries.stream().filter(e -> e.pkg().equals(pkg)).map(Entry::version);
        return complete
                ? versions.max((a, b) -> ArtifactVersion.of(a).compareTo(ArtifactVersion.of(b)))
                : versions.findFirst();
    }
}
