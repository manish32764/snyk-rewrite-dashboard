package com.snykrewrite.dashboard.upgrade.grouping;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Known release trains (in the spirit of Renovate's monorepo group presets), plus an inference rule: jars of one
 * groupId installed at the same version are treated as released together.
 */
public final class ReleaseTrainCatalog {

    public static final String SPRING_BOOT = "spring-boot";
    public static final String SPRING_BOOT_GROUP = "org.springframework.boot";

    private static final List<ReleaseTrain> KNOWN = List.of(
            train(SPRING_BOOT, "Spring Boot", List.of(SPRING_BOOT_GROUP), null, "org.springframework.boot:spring-boot-dependencies", null),
            train("spring-framework", "Spring Framework", List.of("org.springframework"), null, "org.springframework:spring-framework-bom", "spring-framework.version"),
            train("spring-security", "Spring Security", List.of("org.springframework.security"),
                    "spring-security-(jwt|rsa|oauth2-autoconfigure|oauth|kerberos.*|saml2-core)", "org.springframework.security:spring-security-bom", "spring-security.version"),
            train("jackson", "Jackson", List.of("com.fasterxml.jackson.core", "com.fasterxml.jackson.dataformat",
                    "com.fasterxml.jackson.datatype", "com.fasterxml.jackson.module", "com.fasterxml.jackson.jaxrs",
                    "com.fasterxml.jackson.jakarta.rs"), "jackson-annotations", "com.fasterxml.jackson:jackson-bom", "jackson-bom.version"),
            train("netty", "Netty", List.of("io.netty"), "netty-tcnative.*|netty-incubator.*|netty-jni-util", "io.netty:netty-bom", "netty.version"),
            train("tomcat", "Apache Tomcat", List.of("org.apache.tomcat.embed", "org.apache.tomcat"), "tomcat-(jdbc|juli-adapters)", null, "tomcat.version"),
            train("jetty", "Eclipse Jetty", List.of("org.eclipse.jetty", "org.eclipse.jetty.http2", "org.eclipse.jetty.websocket"), null, "org.eclipse.jetty:jetty-bom", "jetty.version"),
            train("undertow", "Undertow", List.of("io.undertow"), null, null, "undertow.version"),
            train("logback", "Logback", List.of("ch.qos.logback"), null, null, "logback.version"),
            train("log4j2", "Log4j 2", List.of("org.apache.logging.log4j"), null, "org.apache.logging.log4j:log4j-bom", "log4j2.version"),
            train("slf4j", "SLF4J", List.of("org.slf4j"), null, null, "slf4j.version"),
            train("micrometer", "Micrometer", List.of("io.micrometer"), "micrometer-tracing.*|context-propagation|micrometer-docs.*", "io.micrometer:micrometer-bom", "micrometer.version"),
            train("hibernate-orm", "Hibernate ORM", List.of("org.hibernate", "org.hibernate.orm"), "hibernate-(validator|commons-annotations)", null, "hibernate.version"),
            train("thymeleaf", "Thymeleaf", List.of("org.thymeleaf"), null, null, "thymeleaf.version"),
            train("bouncycastle", "Bouncy Castle", List.of("org.bouncycastle"), null, null, null),
            train("apache-poi", "Apache POI", List.of("org.apache.poi"), null, null, null),
            train("grpc", "gRPC Java", List.of("io.grpc"), null, "io.grpc:grpc-bom", null),
            train("protobuf", "Protocol Buffers", List.of("com.google.protobuf"), null, "com.google.protobuf:protobuf-bom", null),
            train("kotlin", "Kotlin", List.of("org.jetbrains.kotlin"), null, "org.jetbrains.kotlin:kotlin-bom", "kotlin.version"),
            train("vertx", "Eclipse Vert.x", List.of("io.vertx"), null, "io.vertx:vertx-stack-depchain", null),
            train("elasticsearch", "Elasticsearch", List.of("org.elasticsearch", "org.elasticsearch.client", "org.elasticsearch.plugin"), null, null, "elasticsearch.version"),
            train("hibernate-validator", "Hibernate Validator", List.of("org.hibernate.validator"), null, null, "hibernate-validator.version"),
            train("snakeyaml", "SnakeYAML", List.of("org.yaml"), "snakeyaml-engine", null, "snakeyaml.version"),
            train("mysql", "MySQL Connector/J", List.of("com.mysql", "mysql"), null, null, "mysql.version"),
            train("postgresql", "PostgreSQL JDBC", List.of("org.postgresql"), "r2dbc-postgresql", null, "postgresql.version"),
            train("h2", "H2 Database", List.of("com.h2database"), null, null, "h2.version"),
            train("httpcore5", "Apache HttpCore 5", List.of("org.apache.httpcomponents.core5"), null, null, "httpcore5.version"),
            train("hutool", "Hutool", List.of("cn.hutool"), null, "cn.hutool:hutool-bom", null),
            train("mybatis-plus", "MyBatis-Plus", List.of("com.baomidou"), "dynamic-datasource.*", null, null),
            train("shiro", "Apache Shiro", List.of("org.apache.shiro"), null, null, null),
            train("cxf", "Apache CXF", List.of("org.apache.cxf"), null, null, null),
            train("activemq", "Apache ActiveMQ", List.of("org.apache.activemq"), null, null, "activemq.version"),
            train("xmlsec-santuario", "Apache Santuario", List.of("org.apache.santuario"), null, null, null));

    private ReleaseTrainCatalog() {
    }

    public static Optional<ReleaseTrain> known(PackageCoordinate pkg) {
        return KNOWN.stream().filter(t -> t.contains(pkg)).findFirst();
    }

    public static Optional<ReleaseTrain> byId(String id) {
        return KNOWN.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /**
     * The train of every dependency: a known train, else an inferred one when at least two jars of the same
     * groupId are installed at the same version, else none (the jar stands alone).
     */
    public static Map<String, ReleaseTrain> assign(Collection<VulnerableDependency> deps) {
        Map<String, Long> sameGroupAndVersion = deps.stream()
                .collect(Collectors.groupingBy(d -> d.pkg().namespace() + "@" + d.installedVersion(), Collectors.counting()));
        Map<String, ReleaseTrain> out = new HashMap<>();
        for (VulnerableDependency d : deps) {
            Optional<ReleaseTrain> train = known(d.pkg());
            if (train.isPresent()) {
                out.put(d.key(), train.get());
            } else if (!d.pkg().namespace().isEmpty()
                    && sameGroupAndVersion.getOrDefault(d.pkg().namespace() + "@" + d.installedVersion(), 0L) > 1) {
                String group = d.pkg().namespace();
                out.put(d.key(), new ReleaseTrain("inferred:" + group, group + " (released together)", List.of(group),
                        null, null, null, true));
            }
        }
        return out;
    }

    private static ReleaseTrain train(String id, String name, List<String> groups, String excluded, String bom,
                                      String bootProperty) {
        return new ReleaseTrain(id, name, groups, excluded == null ? null : Pattern.compile(excluded), bom,
                bootProperty, false);
    }
}
