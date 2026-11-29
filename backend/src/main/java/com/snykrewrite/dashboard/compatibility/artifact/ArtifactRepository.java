package com.snykrewrite.dashboard.compatibility.artifact;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** Port over a Maven repository layout (local repository, download cache, remote). */
public interface ArtifactRepository {

    /** @throws ArtifactUnavailableException when the jar exists nowhere */
    Path jar(PackageCoordinate pkg, String version);

    Optional<Path> pom(PackageCoordinate pkg, String version);

    /** All published versions, oldest first. */
    List<String> versions(PackageCoordinate pkg);
}
