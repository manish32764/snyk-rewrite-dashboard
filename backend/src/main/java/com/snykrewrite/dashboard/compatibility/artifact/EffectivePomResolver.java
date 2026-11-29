package com.snykrewrite.dashboard.compatibility.artifact;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A pragmatic "effective POM" for a published artifact: walks the parent chain, merges properties and
 * dependencyManagement (including imported BOMs, one level deep) and interpolates {@code ${...}} versions.
 * It answers one question: which runtime dependencies, at which versions, does {@code pkg@version} declare?
 */
@Component
public class EffectivePomResolver {

    private static final int MAX_PARENT_DEPTH = 8;
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");

    private final ArtifactRepository repository;

    public EffectivePomResolver(ArtifactRepository repository) {
        this.repository = repository;
    }

    public record DeclaredDependency(PackageCoordinate pkg, String version, String scope) {
    }

    public List<DeclaredDependency> runtimeDependencies(PackageCoordinate pkg, String version) {
        Optional<Path> pomPath = repository.pom(pkg, version);
        if (pomPath.isEmpty()) {
            return List.of();
        }
        PomModel pom = PomModel.read(pomPath.get());
        List<PomModel> chain = parentChain(pom);

        Map<String, String> properties = new HashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            PomModel p = chain.get(i);
            properties.putAll(p.properties());
            put(properties, "project.version", p.version());
            put(properties, "project.groupId", p.groupId());
            put(properties, "project.artifactId", p.artifactId());
            if (p.parent() != null) {
                put(properties, "project.parent.version", p.parent().version());
            }
        }
        put(properties, "project.version", pom.version());
        put(properties, "project.groupId", pom.groupId());

        Map<String, String> managed = new LinkedHashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (PomModel.Dependency d : chain.get(i).managedDependencies()) {
                String v = interpolate(d.version(), properties);
                if ("import".equals(d.scope()) && "pom".equals(d.type()) && v != null) {
                    managed.putAll(importedBom(PackageCoordinate.maven(interpolate(d.groupId(), properties),
                            interpolate(d.artifactId(), properties)), v));
                } else if (v != null) {
                    managed.put(key(interpolate(d.groupId(), properties), d.artifactId()), v);
                }
            }
        }

        List<DeclaredDependency> out = new ArrayList<>();
        for (PomModel p : chain) {
            for (PomModel.Dependency d : p.dependencies()) {
                if (!d.isRuntimeRelevant() || d.groupId() == null || d.artifactId() == null) {
                    continue;
                }
                String group = interpolate(d.groupId(), properties);
                String version2 = Optional.ofNullable(interpolate(d.version(), properties))
                        .orElse(managed.get(key(group, d.artifactId())));
                out.add(new DeclaredDependency(PackageCoordinate.maven(group, d.artifactId()), version2,
                        d.scope() == null ? "compile" : d.scope()));
            }
        }
        return out;
    }

    /**
     * Every {@code group:artifact -> version} a BOM manages, as Maven would see it: properties from the parent
     * chain, explicit entries winning over imported BOMs, earlier imports winning over later ones. Imported BOMs
     * are resolved concurrently (two levels deep) because a platform BOM imports dozens of them.
     */
    public Map<String, String> managedVersions(PackageCoordinate bom, String version) {
        return managed(bom, version, 2);
    }

    private Map<String, String> managed(PackageCoordinate bom, String version, int depth) {
        Optional<Path> pomPath = repository.pom(bom, version);
        if (pomPath.isEmpty()) {
            return Map.of();
        }
        PomModel pom = PomModel.read(pomPath.get());
        List<PomModel> chain = parentChain(pom);
        Map<String, String> properties = new HashMap<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            properties.putAll(chain.get(i).properties());
            put(properties, "project.version", chain.get(i).version());
        }
        put(properties, "project.version", pom.version());
        put(properties, "project.groupId", pom.groupId());

        Map<String, String> explicit = new LinkedHashMap<>();
        List<PackageCoordinate> imports = new ArrayList<>();
        List<String> importVersions = new ArrayList<>();
        for (int i = chain.size() - 1; i >= 0; i--) {
            for (PomModel.Dependency d : chain.get(i).managedDependencies()) {
                String v = interpolate(d.version(), properties);
                String g = interpolate(d.groupId(), properties);
                String a = interpolate(d.artifactId(), properties);
                if (v == null || g == null || a == null) {
                    continue;
                }
                if ("import".equals(d.scope())) {
                    imports.add(PackageCoordinate.maven(g, a));
                    importVersions.add(v);
                } else {
                    explicit.put(key(g, a), v);
                }
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        if (depth > 0 && !imports.isEmpty()) {
            java.util.concurrent.Semaphore permits = new java.util.concurrent.Semaphore(12);
            try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                List<java.util.concurrent.Future<Map<String, String>>> futures = new ArrayList<>();
                for (int i = 0; i < imports.size(); i++) {
                    PackageCoordinate coordinate = imports.get(i);
                    String v = importVersions.get(i);
                    futures.add(executor.submit(() -> {
                        permits.acquire();
                        try {
                            return managed(coordinate, v, depth - 1);
                        } catch (RuntimeException unavailable) {
                            return Map.<String, String>of();
                        } finally {
                            permits.release();
                        }
                    }));
                }
                for (var future : futures) {
                    try {
                        future.get().forEach(result::putIfAbsent);
                    } catch (java.util.concurrent.ExecutionException ignored) {
                        // an unavailable imported BOM only loses its own entries
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        result.putAll(explicit);
        return result;
    }

    private Map<String, String> importedBom(PackageCoordinate bom, String version) {
        Map<String, String> managed = new LinkedHashMap<>();
        repository.pom(bom, version).map(PomModel::read).ifPresent(p -> {
            Map<String, String> props = new HashMap<>(p.properties());
            put(props, "project.version", p.version());
            for (PomModel.Dependency d : p.managedDependencies()) {
                String v = interpolate(d.version(), props);
                if (v != null && !"import".equals(d.scope())) {
                    managed.put(key(interpolate(d.groupId(), props), d.artifactId()), v);
                }
            }
        });
        return managed;
    }

    private List<PomModel> parentChain(PomModel pom) {
        List<PomModel> chain = new ArrayList<>(List.of(pom));
        PomModel current = pom;
        for (int depth = 0; depth < MAX_PARENT_DEPTH && current.parent() != null; depth++) {
            PomModel.Parent parent = current.parent();
            if (parent.groupId() == null || parent.artifactId() == null || parent.version() == null) {
                break;
            }
            Optional<Path> parentPom = repository.pom(PackageCoordinate.maven(parent.groupId(), parent.artifactId()),
                    parent.version());
            if (parentPom.isEmpty()) {
                break;
            }
            current = PomModel.read(parentPom.get());
            chain.add(current);
        }
        return chain;
    }

    static String interpolate(String value, Map<String, String> properties) {
        if (value == null) {
            return null;
        }
        String result = value;
        for (int pass = 0; pass < 5 && result.contains("${"); pass++) {
            Matcher m = PROPERTY.matcher(result);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String replacement = properties.getOrDefault(m.group(1), m.group(0));
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(sb);
            result = sb.toString();
        }
        return result.contains("${") ? null : result;
    }

    private static void put(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private static String key(String groupId, String artifactId) {
        return groupId + ":" + artifactId;
    }
}
