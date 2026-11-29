package com.snykrewrite.dashboard.compatibility.workspace;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.compatibility.artifact.EffectivePomResolver;
import com.snykrewrite.dashboard.compatibility.artifact.PomModel;
import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maven strategy. Preferred path: ask Maven itself ({@code dependency:list} with absolute jar paths) - exact,
 * including nearest-wins mediation and dependencyManagement. Fallback when Maven cannot build the model (private
 * repositories, broken parents): declared dependencies of every module POM plus their own runtime dependencies,
 * resolved from the repository. The fallback is flagged {@code complete=false}.
 */
@Component
@Order(1)
class MavenClasspathResolver implements ClasspathResolver {

    private static final Logger log = LoggerFactory.getLogger(MavenClasspathResolver.class);
    private static final Pattern LIST_LINE = Pattern.compile(
            "^\\s*([^:\\s]+):([^:\\s]+):([^:\\s]+)(?::([^:\\s]+))?:([^:\\s]+):(compile|runtime|provided|system|test):(.+?)\\s*$");
    private static final Pattern PROPERTY_REF = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_BUILD_ROOTS = 6;

    private final DashboardProperties.Compatibility config;
    private final ArtifactRepository repository;
    private final EffectivePomResolver poms;

    MavenClasspathResolver(DashboardProperties properties, ArtifactRepository repository, EffectivePomResolver poms) {
        this.config = properties.compatibility();
        this.repository = repository;
        this.poms = poms;
    }

    @Override
    public boolean supports(BuildTool buildTool) {
        return buildTool == BuildTool.MAVEN;
    }

    @Override
    public ResolvedClasspath resolve(Path workspace, BuildDescriptor descriptor) {
        List<String> diagnostics = new ArrayList<>();
        if (config.mavenExecutable() != null && !config.mavenExecutable().isBlank()) {
            try {
                // A repository may hold several independent builds (no aggregator POM at the root).
                Map<String, ResolvedClasspath.Entry> merged = new LinkedHashMap<>();
                boolean allSucceeded = true;
                for (Path buildRoot : buildRoots(workspace, descriptor)) {
                    ResolvedClasspath viaMaven = runMaven(buildRoot, diagnostics);
                    allSucceeded &= viaMaven.complete();
                    viaMaven.entries().forEach(e -> merged.putIfAbsent(e.pkg().displayName() + ":" + e.version(), e));
                }
                if (!merged.isEmpty()) {
                    return new ResolvedClasspath(List.copyOf(merged.values()), allSucceeded, "mvn dependency:list",
                            diagnostics);
                }
            } catch (IOException e) {
                diagnostics.add("Maven could not be started: " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                diagnostics.add("Maven was interrupted");
            }
        }
        return approximateFromPoms(workspace, descriptor, diagnostics);
    }

    /** Top-most POM directories: a pom.xml with no pom.xml in any ancestor directory inside the workspace. */
    static List<Path> buildRoots(Path workspace, BuildDescriptor descriptor) {
        return descriptor.buildFiles().stream()
                .map(Path::getParent)
                .filter(dir -> {
                    for (Path p = dir.getParent(); p != null && p.startsWith(workspace); p = p.getParent()) {
                        if (Files.exists(p.resolve("pom.xml"))) {
                            return false;
                        }
                    }
                    return true;
                })
                .distinct()
                .sorted()
                .limit(MAX_BUILD_ROOTS)
                .toList();
    }

    private ResolvedClasspath runMaven(Path workspace, List<String> diagnostics) throws IOException, InterruptedException {
        Path output = Files.createTempFile("classpath-", ".txt");
        Path log1 = Files.createTempFile("mvn-", ".log");
        try {
            ProcessBuilder pb = new ProcessBuilder(config.mavenExecutable(), "-B", "-q",
                    "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:list",
                    "-DoutputAbsoluteArtifactFilename=true", "-DincludeScope=runtime", "-DappendOutput=true",
                    "-DexcludeTransitive=false", "-Dmdep.outputScope=true", "-DoutputFile=" + output.toAbsolutePath(),
                    "-fae")
                    .directory(workspace.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(log1.toFile());
            Process process = pb.start();
            boolean finished = process.waitFor(config.classpathResolutionTimeout().toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                diagnostics.add("Maven did not finish within " + config.classpathResolutionTimeout());
            } else if (process.exitValue() != 0) {
                List<String> tail = Files.readAllLines(log1, StandardCharsets.UTF_8);
                diagnostics.add("Maven exited with " + process.exitValue() + ": "
                        + String.join(" | ", tail.subList(Math.max(0, tail.size() - 6), tail.size())));
            }
            Map<String, ResolvedClasspath.Entry> entries = new LinkedHashMap<>();
            for (String line : Files.readAllLines(output, StandardCharsets.UTF_8)) {
                int moduleSuffix = line.indexOf(" -- ");
                Matcher m = LIST_LINE.matcher(moduleSuffix > 0 ? line.substring(0, moduleSuffix) : line);
                if (m.matches() && "jar".equals(m.group(3)) && m.group(4) == null) {
                    Path jar = Path.of(m.group(7).trim());
                    if (Files.isRegularFile(jar)) {
                        PackageCoordinate pkg = PackageCoordinate.maven(m.group(1), m.group(2));
                        entries.putIfAbsent(pkg.displayName() + ":" + m.group(5),
                                new ResolvedClasspath.Entry(pkg, m.group(5), m.group(6), jar));
                    }
                }
            }
            return new ResolvedClasspath(List.copyOf(entries.values()), finished && process.exitValue() == 0,
                    "mvn dependency:list", diagnostics);
        } finally {
            Files.deleteIfExists(output);
            Files.deleteIfExists(log1);
        }
    }

    private ResolvedClasspath approximateFromPoms(Path workspace, BuildDescriptor descriptor, List<String> diagnostics) {
        Map<String, ResolvedClasspath.Entry> entries = new LinkedHashMap<>();
        Map<String, String> properties = new HashMap<>();
        List<PomModel> models = new ArrayList<>();
        for (Path pom : descriptor.buildFiles()) {
            try {
                PomModel model = PomModel.read(pom);
                models.add(model);
                properties.putAll(model.properties());
                if (model.version() != null) {
                    properties.putIfAbsent("project.version", model.version());
                }
            } catch (RuntimeException e) {
                diagnostics.add("Unreadable " + workspace.relativize(pom) + ": " + e.getMessage());
            }
        }
        Map<String, String> managed = new HashMap<>();
        models.forEach(m -> m.managedDependencies().forEach(d -> {
            String v = interpolate(d.version(), properties);
            if (v != null && d.groupId() != null) {
                managed.putIfAbsent(interpolate(d.groupId(), properties) + ":" + d.artifactId(), v);
            }
        }));
        for (PomModel model : models) {
            for (PomModel.Dependency d : model.dependencies()) {
                if (!d.isRuntimeRelevant() || d.groupId() == null) {
                    continue;
                }
                String group = interpolate(d.groupId(), properties);
                String version = interpolate(d.version(), properties);
                if (version == null) {
                    version = managed.get(group + ":" + d.artifactId());
                }
                if (group == null || version == null) {
                    continue;
                }
                PackageCoordinate pkg = PackageCoordinate.maven(group, d.artifactId());
                addWithDependencies(pkg, version, entries, diagnostics);
            }
        }
        diagnostics.add("Approximated from module POMs (declared dependencies plus one level of their dependencies); "
                + "versions managed by external parents/BOMs may be missing.");
        return new ResolvedClasspath(List.copyOf(entries.values()), false, "POM approximation", diagnostics);
    }

    private void addWithDependencies(PackageCoordinate pkg, String version, Map<String, ResolvedClasspath.Entry> entries,
                                     List<String> diagnostics) {
        if (!add(pkg, version, entries, diagnostics)) {
            return;
        }
        try {
            for (EffectivePomResolver.DeclaredDependency dep : poms.runtimeDependencies(pkg, version)) {
                if (dep.version() != null) {
                    add(dep.pkg(), dep.version(), entries, diagnostics);
                }
            }
        } catch (RuntimeException e) {
            diagnostics.add("Could not read dependencies of " + pkg + ":" + version);
        }
    }

    private boolean add(PackageCoordinate pkg, String version, Map<String, ResolvedClasspath.Entry> entries,
                        List<String> diagnostics) {
        String key = pkg.displayName() + ":" + version;
        if (entries.containsKey(key)) {
            return false;
        }
        try {
            entries.put(key, new ResolvedClasspath.Entry(pkg, version, "compile", repository.jar(pkg, version)));
            return true;
        } catch (RuntimeException e) {
            log.debug("Skipping {}: {}", key, e.getMessage());
            diagnostics.add("Not resolvable: " + key);
            return false;
        }
    }

    private static String interpolate(String value, Map<String, String> properties) {
        if (value == null) {
            return null;
        }
        String result = value;
        for (int i = 0; i < 5 && result.contains("${"); i++) {
            Matcher m = PROPERTY_REF.matcher(result);
            result = m.replaceAll(r -> Matcher.quoteReplacement(properties.getOrDefault(r.group(1), r.group(0))));
        }
        return result.contains("${") ? null : result;
    }
}
