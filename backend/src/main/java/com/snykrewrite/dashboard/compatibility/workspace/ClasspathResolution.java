package com.snykrewrite.dashboard.compatibility.workspace;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/** Selects the {@link ClasspathResolver} strategy for a workspace's build tool. */
@Component
public class ClasspathResolution {

    private final List<ClasspathResolver> resolvers;

    public ClasspathResolution(List<ClasspathResolver> resolvers) {
        this.resolvers = List.copyOf(resolvers);
    }

    public ResolvedClasspath resolve(Path workspace, BuildDescriptor descriptor) {
        return resolvers.stream()
                .filter(r -> r.supports(descriptor.buildTool()))
                .findFirst()
                .map(r -> r.resolve(workspace, descriptor))
                .orElseGet(() -> ResolvedClasspath.unavailable(
                        "No classpath resolver for build tool " + descriptor.buildTool()));
    }
}
