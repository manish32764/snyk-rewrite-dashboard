package com.snykrewrite.dashboard.compatibility.engine;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiffer;
import com.snykrewrite.dashboard.compatibility.bytecode.ClassContainer;
import com.snykrewrite.dashboard.compatibility.bytecode.JavapApiExtractor;
import com.snykrewrite.dashboard.compatibility.workspace.CompiledClasses;
import com.snykrewrite.dashboard.compatibility.workspace.WorkspaceIntrospectionCache;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Factory: wires the lazy suppliers of an {@link AnalysisContext} to the real adapters. Upgrade-specific facts
 * (jars, API surfaces, POMs) are per analysis; workspace facts come from {@link WorkspaceIntrospectionCache}.
 */
@Component
public class AnalysisContextFactory {

    private final ArtifactRepository artifacts;
    private final EffectivePomResolver poms;
    private final JavapApiExtractor javap;
    private final ApiDiffer differ;
    private final WorkspaceIntrospectionCache workspaces;

    public AnalysisContextFactory(ArtifactRepository artifacts, EffectivePomResolver poms, JavapApiExtractor javap,
                                  ApiDiffer differ, WorkspaceIntrospectionCache workspaces) {
        this.artifacts = artifacts;
        this.poms = poms;
        this.javap = javap;
        this.differ = differ;
        this.workspaces = workspaces;
    }

    public AnalysisContext create(PackageCoordinate pkg, String from, String to, Optional<Path> workspace,
                                  Integer configuredJavaRelease) {
        AnalysisContext.Builder b = AnalysisContext.builder()
                .upgrade(pkg, from, to)
                .workspace(workspace.orElse(null))
                .configuredJavaRelease(configuredJavaRelease)
                .oldJar(() -> ClassContainer.of(artifacts.jar(pkg, from)))
                .newJar(() -> ClassContainer.of(artifacts.jar(pkg, to)))
                .newDeclaredDependencies(() -> poms.runtimeDependencies(pkg, to))
                .oldDeclaredDependencies(() -> poms.runtimeDependencies(pkg, from));
        // The API surfaces and the diff reference the jars through the context so each jar is resolved once.
        AnalysisContext[] self = new AnalysisContext[1];
        b.oldApi(() -> javap.extract(self[0].oldJar()))
                .newApi(() -> javap.extract(self[0].newJar()))
                .diff(() -> differ.diff(self[0].oldApi(), self[0].newApi()));
        workspace.ifPresent(root -> {
            WorkspaceIntrospectionCache.Introspection facts = workspaces.of(root);
            b.build(() -> Optional.of(facts.build()))
                    .classpath(facts::classpath)
                    .sources(() -> Optional.of(facts.sources()))
                    .compiledClassDirs(() -> CompiledClasses.in(root));
        });
        self[0] = b.build();
        return self[0];
    }
}
