package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;

/**
 * Minimum Java release of well-known library lines, and where a line moved from {@code javax.*} to
 * {@code jakarta.*}. These are the facts behind "this upgrade is really a Java 17 migration".
 * Compatibility analyses (class-file versions of the actual jars) refine this when available.
 */
public final class JavaBaselines {

    private record Rule(String groupId, String artifactPrefix, String fromVersion, int java, boolean jakarta) {

        boolean matches(PackageCoordinate pkg) {
            return pkg.namespace().equals(groupId) && (artifactPrefix == null || pkg.name().startsWith(artifactPrefix));
        }
    }

    // Ordered newest line first within each library.
    private static final List<Rule> RULES = List.of(
            new Rule("org.springframework.boot", null, "3.0", 17, true),
            new Rule("org.springframework", "spring-", "6.0", 17, true),
            new Rule("org.springframework.security", null, "6.0", 17, true),
            new Rule("org.springframework.data", "spring-data-commons", "3.0", 17, true),
            new Rule("org.springframework.data", "spring-data-jpa", "3.0", 17, true),
            new Rule("org.springframework.data", "spring-data-redis", "3.0", 17, false),
            new Rule("org.springframework.cloud", null, "4.0", 17, true),
            new Rule("org.springframework.kafka", null, "3.0", 17, false),
            new Rule("org.springframework.amqp", null, "3.0", 17, false),
            new Rule("org.apache.tomcat.embed", null, "11.0", 17, true),
            new Rule("org.apache.tomcat.embed", null, "10.1", 11, true),
            new Rule("org.apache.tomcat.embed", null, "10.0", 8, true),
            new Rule("org.eclipse.jetty", null, "12.0", 17, true),
            new Rule("org.eclipse.jetty", null, "11.0", 11, true),
            new Rule("org.eclipse.jetty", null, "10.0", 11, false),
            new Rule("org.hibernate.validator", null, "9.0", 17, true),
            new Rule("org.hibernate.validator", null, "8.0", 11, true),
            new Rule("org.hibernate.validator", null, "7.0", 8, true),
            new Rule("org.hibernate.orm", null, "7.0", 17, true),
            new Rule("org.hibernate.orm", null, "6.0", 11, true),
            new Rule("org.hibernate", "hibernate-core", "6.0", 11, true),
            new Rule("ch.qos.logback", null, "1.4", 11, false),
            new Rule("jakarta.validation", null, "3.0", 8, true),
            new Rule("jakarta.servlet", null, "5.0", 8, true),
            new Rule("jakarta.persistence", null, "3.0", 8, true),
            new Rule("org.elasticsearch", null, "8.0", 17, false),
            new Rule("io.vertx", null, "5.0", 11, false),
            new Rule("com.github.ben-manes.caffeine", null, "3.0", 11, false),
            new Rule("org.thymeleaf", null, "3.1", 8, true),
            new Rule("org.apache.activemq", null, "6.0", 17, true),
            new Rule("org.flywaydb", null, "10.0", 17, false),
            new Rule("org.liquibase", null, "4.0", 8, false),
            new Rule("org.apache.camel", null, "4.0", 17, true),
            new Rule("org.apache.cxf", null, "4.0", 11, true));

    private JavaBaselines() {
    }

    public static OptionalInt requiredJava(PackageCoordinate pkg, String version) {
        if (version == null) {
            return OptionalInt.empty();
        }
        ArtifactVersion v = ArtifactVersion.of(version);
        return RULES.stream()
                .filter(r -> r.matches(pkg) && v.compareTo(ArtifactVersion.of(r.fromVersion())) >= 0)
                .mapToInt(Rule::java)
                .max();
    }

    /** True when going from {@code from} to {@code to} crosses the javax → jakarta namespace change. */
    public static boolean crossesJakarta(PackageCoordinate pkg, String from, String to) {
        if (from == null || to == null) {
            return false;
        }
        ArtifactVersion a = ArtifactVersion.of(from);
        ArtifactVersion b = ArtifactVersion.of(to);
        // The switch happened once, at the library's first Jakarta release (Tomcat 10.0, Spring 6.0, Hibernate Validator
        // 7.0...). Later rules of the same library (Tomcat 10.1, 11.0) are Java baselines, not another javax -> jakarta move.
        return RULES.stream().filter(r -> r.jakarta() && r.matches(pkg))
                .map(r -> ArtifactVersion.of(r.fromVersion()))
                .min(Comparator.naturalOrder())
                .map(threshold -> a.compareTo(threshold) < 0 && b.compareTo(threshold) >= 0)
                .orElse(false);
    }
}
