package com.snykrewrite.dashboard.compatibility.workspace;

import com.snykrewrite.dashboard.project.domain.BuildTool;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * What the build files say about a workspace.
 *
 * @param javaReleaseByBuildFile Java release each build file compiles for (source/target/release/toolchain)
 */
public record BuildDescriptor(BuildTool buildTool, List<Path> buildFiles, Map<String, Integer> javaReleaseByBuildFile) {

    public BuildDescriptor {
        buildFiles = List.copyOf(buildFiles);
        javaReleaseByBuildFile = Map.copyOf(javaReleaseByBuildFile);
    }

    /**
     * The strictest (lowest) Java release any module targets. A dependency must run on it, so this is the bound a
     * new jar's class-file version is checked against.
     */
    public OptionalInt minimumJavaRelease() {
        return javaReleaseByBuildFile.values().stream().mapToInt(Integer::intValue).min();
    }
}
