package com.snykrewrite.dashboard.compatibility.engine;

import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver.DeclaredDependency;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiDiff;
import com.snykrewrite.dashboard.compatibility.bytecode.ApiSurface;
import com.snykrewrite.dashboard.compatibility.bytecode.ClassContainer;
import com.snykrewrite.dashboard.compatibility.workspace.BuildDescriptor;
import com.snykrewrite.dashboard.compatibility.workspace.ResolvedClasspath;
import com.snykrewrite.dashboard.compatibility.workspace.SourceIndex;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;

/**
 * Everything the checks may need about one upgrade, computed lazily and at most once (see {@link Lazy}).
 * Checks depend on this read-only view, never on each other, so they can be added, removed or reordered freely.
 */
public final class AnalysisContext {

    private final PackageCoordinate pkg;
    private final String fromVersion;
    private final String toVersion;
    private final Optional<Path> workspace;
    private final Integer configuredJavaRelease;
    private final Supplier<Optional<BuildDescriptor>> build;
    private final Supplier<ClassContainer> oldJar;
    private final Supplier<ClassContainer> newJar;
    private final Supplier<ApiSurface> oldApi;
    private final Supplier<ApiSurface> newApi;
    private final Supplier<ApiDiff> diff;
    private final Supplier<ResolvedClasspath> classpath;
    private final Supplier<Optional<SourceIndex>> sources;
    private final Supplier<List<Path>> compiledClassDirs;
    private final Supplier<List<DeclaredDependency>> newDeclaredDependencies;
    private final Supplier<List<DeclaredDependency>> oldDeclaredDependencies;

    AnalysisContext(Builder b) {
        this.pkg = b.pkg;
        this.fromVersion = b.fromVersion;
        this.toVersion = b.toVersion;
        this.workspace = Optional.ofNullable(b.workspace);
        this.configuredJavaRelease = b.configuredJavaRelease;
        this.build = Lazy.of(b.build);
        this.oldJar = Lazy.of(b.oldJar);
        this.newJar = Lazy.of(b.newJar);
        this.oldApi = Lazy.of(b.oldApi);
        this.newApi = Lazy.of(b.newApi);
        this.diff = Lazy.of(b.diff);
        this.classpath = Lazy.of(b.classpath);
        this.sources = Lazy.of(b.sources);
        this.compiledClassDirs = Lazy.of(b.compiledClassDirs);
        this.newDeclaredDependencies = Lazy.of(b.newDeclaredDependencies);
        this.oldDeclaredDependencies = Lazy.of(b.oldDeclaredDependencies);
    }

    public PackageCoordinate pkg() { return pkg; }
    public String fromVersion() { return fromVersion; }
    public String toVersion() { return toVersion; }
    public Optional<Path> workspace() { return workspace; }
    public Optional<BuildDescriptor> build() { return build.get(); }
    public ClassContainer oldJar() { return oldJar.get(); }
    public ClassContainer newJar() { return newJar.get(); }
    public ApiSurface oldApi() { return oldApi.get(); }
    public ApiSurface newApi() { return newApi.get(); }
    public ApiDiff diff() { return diff.get(); }
    public ResolvedClasspath classpath() { return classpath.get(); }
    public Optional<SourceIndex> sources() { return sources.get(); }
    public List<Path> compiledClassDirs() { return compiledClassDirs.get(); }
    public List<DeclaredDependency> newDeclaredDependencies() { return newDeclaredDependencies.get(); }
    public List<DeclaredDependency> oldDeclaredDependencies() { return oldDeclaredDependencies.get(); }

    /** User override first, then the strictest release found in build files. */
    public OptionalInt projectJavaRelease() {
        if (configuredJavaRelease != null) {
            return OptionalInt.of(configuredJavaRelease);
        }
        return build().map(BuildDescriptor::minimumJavaRelease).orElse(OptionalInt.empty());
    }

    /** Value for jdeps {@code --multi-release}: the project's release when 9+, else the base entries. */
    public String multiRelease() {
        OptionalInt release = projectJavaRelease();
        return release.isPresent() && release.getAsInt() >= 9 ? Integer.toString(release.getAsInt()) : "base";
    }

    static Builder builder() {
        return new Builder();
    }

    /** Builder: the factory wires suppliers; tests can wire fakes. */
    static final class Builder {
        private PackageCoordinate pkg;
        private String fromVersion;
        private String toVersion;
        private Path workspace;
        private Integer configuredJavaRelease;
        private Supplier<Optional<BuildDescriptor>> build = Optional::empty;
        private Supplier<ClassContainer> oldJar;
        private Supplier<ClassContainer> newJar;
        private Supplier<ApiSurface> oldApi;
        private Supplier<ApiSurface> newApi;
        private Supplier<ApiDiff> diff;
        private Supplier<ResolvedClasspath> classpath = () -> ResolvedClasspath.unavailable("not resolved");
        private Supplier<Optional<SourceIndex>> sources = Optional::empty;
        private Supplier<List<Path>> compiledClassDirs = List::of;
        private Supplier<List<DeclaredDependency>> newDeclaredDependencies = List::of;
        private Supplier<List<DeclaredDependency>> oldDeclaredDependencies = List::of;

        Builder upgrade(PackageCoordinate pkg, String from, String to) {
            this.pkg = pkg;
            this.fromVersion = from;
            this.toVersion = to;
            return this;
        }

        Builder workspace(Path workspace) { this.workspace = workspace; return this; }
        Builder configuredJavaRelease(Integer release) { this.configuredJavaRelease = release; return this; }
        Builder build(Supplier<Optional<BuildDescriptor>> s) { this.build = s; return this; }
        Builder oldJar(Supplier<ClassContainer> s) { this.oldJar = s; return this; }
        Builder newJar(Supplier<ClassContainer> s) { this.newJar = s; return this; }
        Builder oldApi(Supplier<ApiSurface> s) { this.oldApi = s; return this; }
        Builder newApi(Supplier<ApiSurface> s) { this.newApi = s; return this; }
        Builder diff(Supplier<ApiDiff> s) { this.diff = s; return this; }
        Builder classpath(Supplier<ResolvedClasspath> s) { this.classpath = s; return this; }
        Builder sources(Supplier<Optional<SourceIndex>> s) { this.sources = s; return this; }
        Builder compiledClassDirs(Supplier<List<Path>> s) { this.compiledClassDirs = s; return this; }
        Builder newDeclaredDependencies(Supplier<List<DeclaredDependency>> s) { this.newDeclaredDependencies = s; return this; }
        Builder oldDeclaredDependencies(Supplier<List<DeclaredDependency>> s) { this.oldDeclaredDependencies = s; return this; }

        AnalysisContext build() {
            return new AnalysisContext(this);
        }
    }
}
