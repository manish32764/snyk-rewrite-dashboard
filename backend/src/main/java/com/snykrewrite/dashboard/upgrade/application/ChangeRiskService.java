package com.snykrewrite.dashboard.upgrade.application;

import com.snykrewrite.dashboard.compatibility.artifact.ArtifactRepository;
import com.snykrewrite.dashboard.compatibility.bytecode.ClassContainer;
import com.snykrewrite.dashboard.compatibility.workspace.SourceIndex;
import com.snykrewrite.dashboard.compatibility.workspace.WorkspaceFiles;
import com.snykrewrite.dashboard.compatibility.workspace.WorkspaceIntrospectionCache;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * "Will overriding this jar break my repository?" - the facts a reference app cannot know: whether the
 * repository's own code imports the jar, and which of its settings configure what the jar does. A reference app
 * runs with default settings and none of the repository's code, so either one means its proof does not carry over.
 */
@Service
public class ChangeRiskService {

    private static final Logger log = LoggerFactory.getLogger(ChangeRiskService.class);
    private static final int SAMPLES = 5;
    private static final Pattern CONFIG_FILE = Pattern.compile("(application|bootstrap)([-.][\\w-]+)?\\.(ya?ml|properties)");

    /**
     * Settings prefixes by library (groupId, or groupId:artifactId prefix). Spring Boot binds these onto the
     * library, so a version change can change what they do - or reject them.
     */
    private static final Map<String, List<String>> SETTINGS = new LinkedHashMap<>();

    static {
        SETTINGS.put("org.apache.tomcat", List.of("server.tomcat.", "server.servlet.", "server.max-http-", "server.compression.",
                "server.ssl.", "server.http2.", "spring.servlet.multipart."));
        SETTINGS.put("org.eclipse.jetty", List.of("server.jetty.", "server.servlet.", "server.ssl.", "server.http2.", "spring.servlet.multipart."));
        SETTINGS.put("io.undertow", List.of("server.undertow.", "server.servlet.", "server.ssl.", "server.http2.", "spring.servlet.multipart."));
        SETTINGS.put("io.netty", List.of("server.netty.", "spring.redis.lettuce.", "spring.data.redis.lettuce.", "spring.cloud.gateway.httpclient.",
                "reactor."));
        SETTINGS.put("io.projectreactor", List.of("server.netty.", "spring.cloud.gateway.httpclient.", "spring.webflux."));
        SETTINGS.put("com.fasterxml.jackson", List.of("spring.jackson.", "spring.mvc.converters.", "spring.http.converters."));
        SETTINGS.put("tools.jackson", List.of("spring.jackson."));
        SETTINGS.put("ch.qos.logback", List.of("logging."));
        SETTINGS.put("org.apache.logging.log4j", List.of("logging."));
        SETTINGS.put("org.thymeleaf", List.of("spring.thymeleaf."));
        SETTINGS.put("org.hibernate", List.of("spring.jpa.", "spring.datasource."));
        SETTINGS.put("io.lettuce", List.of("spring.redis.", "spring.data.redis."));
        SETTINGS.put("redis.clients", List.of("spring.redis.", "spring.data.redis."));
        SETTINGS.put("org.redisson", List.of("spring.redis.", "spring.data.redis.", "redisson."));
        SETTINGS.put("org.apache.kafka", List.of("spring.kafka."));
        SETTINGS.put("org.springframework.kafka", List.of("spring.kafka."));
        SETTINGS.put("org.springframework.amqp", List.of("spring.rabbitmq."));
        SETTINGS.put("com.rabbitmq", List.of("spring.rabbitmq."));
        SETTINGS.put("org.springframework.security", List.of("spring.security."));
        SETTINGS.put("org.elasticsearch", List.of("spring.elasticsearch.", "spring.data.elasticsearch."));
        SETTINGS.put("co.elastic", List.of("spring.elasticsearch.", "spring.data.elasticsearch."));
        SETTINGS.put("org.mongodb", List.of("spring.data.mongodb.", "spring.mongodb."));
        SETTINGS.put("com.mysql", List.of("spring.datasource."));
        SETTINGS.put("mysql", List.of("spring.datasource."));
        SETTINGS.put("org.postgresql", List.of("spring.datasource."));
        SETTINGS.put("com.zaxxer", List.of("spring.datasource.hikari."));
        SETTINGS.put("com.alibaba:druid", List.of("spring.datasource.druid.", "spring.datasource."));
        SETTINGS.put("org.mybatis", List.of("mybatis.", "mybatis-plus."));
        SETTINGS.put("com.baomidou", List.of("mybatis-plus.", "mybatis."));
        SETTINGS.put("org.flywaydb", List.of("spring.flyway."));
        SETTINGS.put("org.liquibase", List.of("spring.liquibase."));
        SETTINGS.put("io.micrometer", List.of("management.metrics.", "management.observations.", "management.tracing."));
        SETTINGS.put("org.springdoc", List.of("springdoc."));
        SETTINGS.put("com.alibaba.nacos", List.of("spring.cloud.nacos.", "nacos."));
        SETTINGS.put("com.alibaba.cloud", List.of("spring.cloud.nacos.", "spring.cloud.sentinel.", "spring.cloud.alibaba."));
        SETTINGS.put("org.springframework.cloud", List.of("spring.cloud.", "eureka.", "feign.", "management."));
        SETTINGS.put("org.springframework.boot", List.of("spring.", "server.", "management.", "logging."));
        SETTINGS.put("org.springframework", List.of("spring.mvc.", "spring.web.", "spring.main.", "spring.aop."));
        SETTINGS.put("org.yaml", List.of());
        SETTINGS.put("de.codecentric", List.of("spring.boot.admin."));
        SETTINGS.put("io.minio", List.of("minio."));
        SETTINGS.put("com.xuxueli", List.of("xxl.job."));
        SETTINGS.put("cn.dev33", List.of("sa-token."));
    }

    public record JarRef(String packageName, String version) {
    }

    public record ConfigSetting(String key, String file) {
    }

    /**
     * @param usage    USED (first-party code imports the jar), NOT_USED, NO_SOURCES (code not on disk)
     * @param packages the jar's top-level packages, for the reader
     * @param settings repository settings that configure what the jar does
     * @param jarRead  false when the jar could not be downloaded and its packages were guessed from the groupId
     */
    public record JarRisk(String packageName, String version, String usage, int files, List<SourceIndex.Usage> samples,
                          List<String> packages, List<ConfigSetting> settings, boolean jarRead) {
    }

    private final ProjectService projects;
    private final WorkspaceIntrospectionCache workspaces;
    private final ArtifactRepository artifacts;
    private final Map<String, Set<String>> packageCache = new ConcurrentHashMap<>();

    public ChangeRiskService(ProjectService projects, WorkspaceIntrospectionCache workspaces, ArtifactRepository artifacts) {
        this.projects = projects;
        this.workspaces = workspaces;
        this.artifacts = artifacts;
    }

    public List<JarRisk> assess(long projectId, List<JarRef> jars) {
        Optional<Path> workspace = projects.locateWorkspace(projects.get(projectId));
        Optional<SourceIndex> sources = workspace.map(root -> workspaces.of(root).sources());
        Map<String, String> settings = workspace.map(ChangeRiskService::settings).orElse(Map.of());
        List<JarRef> unique = jars.stream().distinct().toList();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<JarRisk>> futures = unique.stream()
                    .map(j -> executor.submit(() -> assess(j, sources, settings))).toList();
            List<JarRisk> out = new ArrayList<>();
            for (Future<JarRisk> f : futures) {
                try {
                    out.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted", e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
            return out;
        }
    }

    private JarRisk assess(JarRef jar, Optional<SourceIndex> sources, Map<String, String> settings) {
        PackageCoordinate pkg = PackageCoordinate.parse(jar.packageName(), PackageCoordinate.MAVEN);
        Set<String> packages = packagesOf(pkg, jar.version());
        boolean jarRead = !packages.isEmpty();
        if (!jarRead) {
            packages = Set.of(pkg.namespace());
        }
        // Servers and implementations bundle standard APIs (Tomcat carries jakarta.servlet): code written against the
        // standard does not depend on the implementation. Only a pure API jar counts its jakarta / javax packages.
        Set<String> own = packages.stream().filter(p -> !isStandardApi(p)).collect(Collectors.toSet());
        if (!own.isEmpty()) {
            packages = own;
        }
        List<ConfigSetting> related = relatedSettings(pkg, settings);
        List<String> top = topLevel(packages);
        if (sources.isEmpty()) {
            return new JarRisk(jar.packageName(), jar.version(), "NO_SOURCES", 0, List.of(), top, related, jarRead);
        }
        SourceIndex.PackageUsage usage = jarRead ? sources.get().packageUsages(packages, SAMPLES)
                : sources.get().packageUsages(prefixesOf(sources.get(), pkg.namespace()), SAMPLES);
        return new JarRisk(jar.packageName(), jar.version(), usage.files() > 0 ? "USED" : "NOT_USED", usage.files(),
                usage.samples(), top, related, jarRead);
    }

    private static boolean isStandardApi(String pkg) {
        return pkg.startsWith("jakarta.") || pkg.startsWith("javax.");
    }

    /** Without the jar, every imported package under the groupId counts as the jar's. */
    private static Set<String> prefixesOf(SourceIndex index, String group) {
        return index.externalImportedPackages().keySet().stream()
                .filter(p -> p.equals(group) || p.startsWith(group + "."))
                .collect(Collectors.toSet());
    }

    private Set<String> packagesOf(PackageCoordinate pkg, String version) {
        return packageCache.computeIfAbsent(pkg.displayName() + "@" + version, k -> {
            try {
                Set<String> out = new TreeSet<>();
                for (String name : ClassContainer.of(artifacts.jar(pkg, version)).classNames()) {
                    int dot = name.lastIndexOf('.');
                    if (dot > 0) {
                        out.add(name.substring(0, dot));
                    }
                }
                return out;
            } catch (RuntimeException e) {
                log.debug("Could not read {}@{}: {}", pkg.displayName(), version, e.getMessage());
                return Set.of();
            }
        });
    }

    /** The shortest packages that cover all others: io.netty.buffer, io.netty.handler... become io.netty.* only if they share it. */
    private static List<String> topLevel(Set<String> packages) {
        List<String> sorted = new ArrayList<>(new TreeSet<>(packages));
        List<String> out = new ArrayList<>();
        for (String p : sorted) {
            if (out.stream().noneMatch(o -> p.startsWith(o + "."))) {
                out.add(p);
            }
        }
        return out.size() > 6 ? out.subList(0, 6) : out;
    }

    private static List<ConfigSetting> relatedSettings(PackageCoordinate pkg, Map<String, String> settings) {
        String ga = pkg.namespace() + ":" + pkg.name();
        List<String> prefixes = SETTINGS.entrySet().stream()
                .filter(e -> e.getKey().contains(":") ? ga.startsWith(e.getKey())
                        : pkg.namespace().equals(e.getKey()) || pkg.namespace().startsWith(e.getKey() + "."))
                .max(java.util.Comparator.comparingInt(e -> e.getKey().length()))
                .map(Map.Entry::getValue).orElse(List.of());
        return settings.entrySet().stream()
                .filter(e -> prefixes.stream().anyMatch(p -> e.getKey().startsWith(p)))
                .map(e -> new ConfigSetting(e.getKey(), e.getValue()))
                .limit(40)
                .toList();
    }

    // ------------------------------------------------------------------------------------- repository settings

    /** Every setting key in the repository's application / bootstrap files, with the file it is in. */
    static Map<String, String> settings(Path root) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Path file : WorkspaceFiles.find(root, p -> CONFIG_FILE.matcher(p.getFileName().toString()).matches()
                && !p.toString().replace('\\', '/').contains("/test/"))) {
            String rel = root.relativize(file).toString().replace('\\', '/');
            try {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                List<String> keys = file.getFileName().toString().endsWith(".properties") ? propertyKeys(lines) : yamlKeys(lines);
                keys.forEach(k -> out.putIfAbsent(k, rel));
            } catch (IOException | RuntimeException e) {
                log.debug("Could not read {}: {}", file, e.getMessage());
            }
        }
        return out;
    }

    static List<String> propertyKeys(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("!")) {
                continue;
            }
            int sep = indexOfSeparator(t);
            if (sep > 0) {
                out.add(t.substring(0, sep).strip());
            }
        }
        return out;
    }

    private static int indexOfSeparator(String t) {
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '=' || c == ':') {
                return i;
            }
        }
        return -1;
    }

    private static final Pattern YAML_KEY = Pattern.compile("^(\\s*)(?:-\\s+)?([\\w.\\-\\[\\]\"']+)\\s*:(\\s|$)");

    /** Flattens YAML mappings into dotted keys (leaf keys only). Good enough for Spring configuration files. */
    static List<String> yamlKeys(List<String> lines) {
        List<String> out = new ArrayList<>();
        List<int[]> indents = new ArrayList<>();
        List<String> path = new ArrayList<>();
        for (String raw : lines) {
            if (raw.strip().isEmpty() || raw.strip().startsWith("#")) {
                continue;
            }
            if (raw.strip().equals("---")) {
                indents.clear();
                path.clear();
                continue;
            }
            Matcher m = YAML_KEY.matcher(raw);
            if (!m.find()) {
                continue;
            }
            int indent = m.group(1).length();
            String key = m.group(2).replace("\"", "").replace("'", "");
            while (!indents.isEmpty() && indents.getLast()[0] >= indent) {
                indents.removeLast();
                path.removeLast();
            }
            path.add(key);
            indents.add(new int[]{indent});
            String value = raw.substring(m.end()).strip();
            if (!value.isEmpty() && !value.startsWith("#")) {
                out.add(String.join(".", path));
            }
        }
        return out;
    }
}
