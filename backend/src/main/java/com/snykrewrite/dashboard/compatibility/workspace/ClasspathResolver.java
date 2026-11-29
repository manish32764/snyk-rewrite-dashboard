package com.snykrewrite.dashboard.compatibility.workspace;

import com.snykrewrite.dashboard.project.domain.BuildTool;

import java.nio.file.Path;

/**
 * Port: produce a workspace's runtime classpath. One implementation per build tool; new build tools are new
 * beans (Open/Closed). {@link ClasspathResolution} picks the first that supports the workspace.
 */
public interface ClasspathResolver {

    boolean supports(BuildTool buildTool);

    ResolvedClasspath resolve(Path workspace, BuildDescriptor descriptor);
}
