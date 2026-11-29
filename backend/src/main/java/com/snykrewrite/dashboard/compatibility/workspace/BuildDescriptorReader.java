package com.snykrewrite.dashboard.compatibility.workspace;

import com.snykrewrite.dashboard.compatibility.artifact.PomModel;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Maven and Gradle build files for the facts compatibility analysis needs - chiefly the Java release each
 * module compiles for. Maven: {@code maven.compiler.release|source|target}, {@code java.version}, compiler-plugin
 * {@code <release>/<source>}; properties inherited from in-repo parents. Gradle: {@code sourceCompatibility},
 * {@code JavaVersion.VERSION_x}, toolchain {@code JavaLanguageVersion.of(x)}, {@code jvmTarget}.
 */
@Component
public class BuildDescriptorReader {

    private static final List<String> MAVEN_JAVA_PROPERTIES = List.of("maven.compiler.release",
            "maven.compiler.source", "maven.compiler.target", "java.version", "jdk.version", "java.source.version");
    private static final Pattern PLUGIN_RELEASE = Pattern.compile("<(?:release|source)>\\s*([^<\\s]+)\\s*</");
    private static final Pattern PROPERTY_REF = Pattern.compile("\\$\\{([^}]+)}");
    private static final List<Pattern> GRADLE_PATTERNS = List.of(
            Pattern.compile("JavaLanguageVersion\\.of\\(\\s*['\"]?(\\d+)"),
            Pattern.compile("sourceCompatibility\\s*=?\\s*(?:JavaVersion\\.VERSION_)?['\"]?([\\d._]+)"),
            Pattern.compile("targetCompatibility\\s*=?\\s*(?:JavaVersion\\.VERSION_)?['\"]?([\\d._]+)"),
            Pattern.compile("jvmTarget\\s*=?\\s*(?:JvmTarget\\.JVM_)?['\"]?([\\d._]+)"));

    public BuildDescriptor read(Path workspace) {
        List<Path> poms = WorkspaceFiles.find(workspace, p -> p.getFileName().toString().equals("pom.xml"));
        List<Path> gradle = WorkspaceFiles.find(workspace, p -> {
            String n = p.getFileName().toString();
            return n.equals("build.gradle") || n.equals("build.gradle.kts");
        });
        Map<String, Integer> releases = new HashMap<>();
        if (!poms.isEmpty()) {
            Map<Path, PomModel> models = new HashMap<>();
            for (Path pom : poms) {
                try {
                    models.put(pom, PomModel.read(pom));
                } catch (RuntimeException ignored) {
                    // malformed module POMs are reported by the classpath step, not here
                }
            }
            models.forEach((path, model) -> mavenRelease(path, model, models)
                    .ifPresent(r -> releases.put(workspace.relativize(path).toString().replace('\\', '/'), r)));
            return new BuildDescriptor(BuildTool.MAVEN, poms, releases);
        }
        for (Path file : gradle) {
            gradleRelease(file).ifPresent(r -> releases.put(workspace.relativize(file).toString().replace('\\', '/'), r));
        }
        return new BuildDescriptor(gradle.isEmpty() ? BuildTool.UNKNOWN : BuildTool.GRADLE, gradle, releases);
    }

    private Optional<Integer> mavenRelease(Path pomPath, PomModel pom, Map<Path, PomModel> all) {
        Map<String, String> properties = inheritedProperties(pomPath, pom, all);
        for (String key : MAVEN_JAVA_PROPERTIES) {
            Optional<Integer> v = parseRelease(resolve(properties.get(key), properties));
            if (v.isPresent()) {
                return v;
            }
        }
        try {
            Matcher m = PLUGIN_RELEASE.matcher(Files.readString(pomPath, StandardCharsets.UTF_8));
            while (m.find()) {
                Optional<Integer> v = parseRelease(resolve(m.group(1), properties));
                if (v.isPresent()) {
                    return v;
                }
            }
        } catch (IOException ignored) {
            // unreadable file: no release information
        }
        return Optional.empty();
    }

    /** Child properties override the in-repo parent chain (relativePath default ../pom.xml). */
    private Map<String, String> inheritedProperties(Path pomPath, PomModel pom, Map<Path, PomModel> all) {
        Map<String, String> merged = new HashMap<>();
        Path parentDir = pomPath.getParent().getParent();
        if (pom.parent() != null && parentDir != null) {
            Path parentPom = parentDir.resolve("pom.xml");
            PomModel parent = all.get(parentPom);
            if (parent != null && parent != pom) {
                merged.putAll(inheritedProperties(parentPom, parent, all));
            }
        }
        merged.putAll(pom.properties());
        return merged;
    }

    private static String resolve(String value, Map<String, String> properties) {
        if (value == null) {
            return null;
        }
        String result = value;
        for (int i = 0; i < 5 && result.contains("${"); i++) {
            Matcher m = PROPERTY_REF.matcher(result);
            result = m.replaceAll(r -> Matcher.quoteReplacement(properties.getOrDefault(r.group(1), "")));
        }
        return result;
    }

    private Optional<Integer> gradleRelease(Path file) {
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            for (Pattern p : GRADLE_PATTERNS) {
                Matcher m = p.matcher(text);
                if (m.find()) {
                    Optional<Integer> v = parseRelease(m.group(1));
                    if (v.isPresent()) {
                        return v;
                    }
                }
            }
        } catch (IOException ignored) {
            // unreadable file
        }
        return Optional.empty();
    }

    /** "1.8" / "1_8" / "8" -&gt; 8, "17" -&gt; 17. */
    static Optional<Integer> parseRelease(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String v = raw.trim().replace('_', '.');
        if (v.startsWith("1.")) {
            v = v.substring(2);
        }
        int dot = v.indexOf('.');
        if (dot > 0) {
            v = v.substring(0, dot);
        }
        try {
            int release = Integer.parseInt(v);
            return release >= 1 && release <= 99 ? Optional.of(release) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
