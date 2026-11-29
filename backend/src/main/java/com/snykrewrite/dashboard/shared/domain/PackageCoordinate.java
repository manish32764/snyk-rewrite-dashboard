package com.snykrewrite.dashboard.shared.domain;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * Version-less package identity. For Maven, namespace = groupId and name = artifactId.
 * <p>
 * The canonical cross-tool identifier is the <a href="https://github.com/package-url/purl-spec">Package URL</a>
 * ({@code pkg:maven/org.apache.logging.log4j/log4j-core@2.17.1}); both the Snyk REST API and OSV.dev accept it,
 * and it maps one-to-one onto Maven/Gradle {@code group:artifact:version} coordinates.
 */
public record PackageCoordinate(String ecosystem, String namespace, String name) {

    public static final String MAVEN = "maven";

    public PackageCoordinate {
        Objects.requireNonNull(ecosystem, "ecosystem");
        Objects.requireNonNull(name, "name");
        ecosystem = ecosystem.toLowerCase(Locale.ROOT);
        namespace = namespace == null ? "" : namespace.trim();
        name = name.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Package name must not be blank");
        }
    }

    public static PackageCoordinate maven(String groupId, String artifactId) {
        return new PackageCoordinate(MAVEN, groupId, artifactId);
    }

    /**
     * Parses {@code group:artifact} (Maven) or a bare name (treated as {@code fallbackEcosystem}).
     * Tolerates {@code group:artifact@version} and {@code group:artifact:version}; the version is dropped.
     */
    public static PackageCoordinate parse(String raw, String fallbackEcosystem) {
        String text = raw.trim();
        int at = text.lastIndexOf('@');
        if (at > 0) {
            text = text.substring(0, at);
        }
        String[] parts = text.split(":");
        if (parts.length >= 2) {
            return maven(parts[0], parts[1]);
        }
        return new PackageCoordinate(fallbackEcosystem == null ? "generic" : fallbackEcosystem, "", text);
    }

    public boolean isMaven() {
        return MAVEN.equals(ecosystem);
    }

    /** {@code group:artifact} for Maven, bare name otherwise. */
    public String displayName() {
        return namespace.isEmpty() ? name : namespace + ":" + name;
    }

    public String purl(String version) {
        String base = namespace.isEmpty()
                ? "pkg:%s/%s".formatted(ecosystem, name)
                : "pkg:%s/%s/%s".formatted(ecosystem, namespace, name);
        return version == null || version.isBlank()
                ? base
                : base + "@" + URLEncoder.encode(version, StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return displayName();
    }
}
