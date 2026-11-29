package com.snykrewrite.dashboard.usage;

import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.upgrade.application.ChangeRiskService;
import com.snykrewrite.dashboard.verification.application.BuildTools;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Declared dependencies the repository does not use, found by Maven itself ({@code dependency:analyze} reads the
 * compiled bytecode), then sorted: Maven cannot see run-time use (starters, JDBC drivers, logging bindings, things
 * named in configuration), so each finding says whether it is probably removable, needed at run time, or only used
 * while compiling - and how many vulnerabilities would disappear with it.
 */
@Service
public class DependencyAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(DependencyAnalysisService.class);
    private static final Pattern MODULE = Pattern.compile("--- dependency:[^:]+:analyze \\(default-cli\\) @ (\\S+) ---");
    private static final Pattern ENTRY = Pattern.compile("^\\[WARNING]\\s{3,}(\\S+)$");
    private static final Duration TIMEOUT = Duration.ofMinutes(15);

    public enum Verdict { REMOVE, CHECK, KEEP, KEEP_CHANGE_SCOPE, DECLARE }

    public record Finding(long id, String module, String coordinate, String version, String scope, String finding,
                          String category, Verdict verdict, String reason, List<String> removesJars, SeverityCounts removesVulns,
                          String proofStatus, JsonNode proof) {
    }

    public record Analysis(long projectId, String status, String error, int modules, Instant startedAt, Instant finishedAt,
                           List<Finding> findings, boolean running) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ProjectService projects;
    private final BuildTools tools;
    private final ChangeRiskService risks;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dependency-analysis");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean portfolioRunning = new AtomicBoolean();

    DependencyAnalysisService(JdbcClient jdbc, JsonMapper json, ProjectService projects, BuildTools tools, ChangeRiskService risks) {
        this.jdbc = jdbc;
        this.json = json;
        this.projects = projects;
        this.tools = tools;
        this.risks = risks;
    }

    // ------------------------------------------------------------------------------------------------- running

    public Analysis request(long projectId) {
        jdbc.sql("""
                INSERT INTO dependency_analysis (project_id, status, started_at, finished_at, error) VALUES (?, 'RUNNING', now(), NULL, NULL)
                ON CONFLICT (project_id) DO UPDATE SET status = 'RUNNING', started_at = now(), finished_at = NULL, error = NULL
                """).param(projectId).update();
        executor.submit(() -> run(projectId));
        return get(projectId);
    }

    /** Every Maven repository not analysed yet (or all), one after another in the background. */
    public Map<String, Object> requestAll(boolean all) {
        if (portfolioRunning.compareAndSet(false, true)) {
            List<Long> ids = jdbc.sql(all ? "SELECT id FROM project ORDER BY id"
                    : "SELECT p.id FROM project p LEFT JOIN dependency_analysis a ON a.project_id = p.id WHERE a.project_id IS NULL ORDER BY p.id")
                    .query(Long.class).list();
            executor.submit(() -> {
                try {
                    for (long id : ids) {
                        jdbc.sql("""
                                INSERT INTO dependency_analysis (project_id, status) VALUES (?, 'RUNNING')
                                ON CONFLICT (project_id) DO UPDATE SET status = 'RUNNING', started_at = now(), finished_at = NULL
                                """).param(id).update();
                        run(id);
                    }
                } finally {
                    portfolioRunning.set(false);
                }
            });
        }
        return status();
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        jdbc.sql("SELECT status, count(*) FROM dependency_analysis GROUP BY 1").query((rs, n) -> m.put(rs.getString(1), rs.getInt(2))).list();
        m.put("repositories", jdbc.sql("SELECT count(*) FROM project").query(Integer.class).single());
        m.put("running", portfolioRunning.get());
        return m;
    }

    private void run(long projectId) {
        Path dir = null;
        try {
            var project = projects.get(projectId);
            Path workspace = projects.locateWorkspace(project).orElse(null);
            if (workspace == null || !Files.exists(workspace.resolve("pom.xml"))) {
                finish(projectId, "UNSUPPORTED", workspace == null ? "Sources not found." : "Not a Maven build (Gradle has no dependency:analyze).", 0);
                return;
            }
            dir = Files.createDirectories(tools.workDir().resolve("analyze-" + projectId));
            Path copy = dir.resolve("repo");
            tools.copyRepository(workspace, copy); // compiles in a copy: the repository itself stays untouched
            Path logFile = dir.resolve("analyze.log");
            int java = project.getJavaRelease() == null ? 17 : Math.max(17, project.getJavaRelease());
            var result = tools.run(tools.maven(List.of("-B", "-fae", "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:analyze",
                    "-Dmaven.test.skip=true", "-Denforcer.skip=true", "-Dcheckstyle.skip=true", "-Dspotbugs.skip=true", "-Djacoco.skip=true",
                    "-Dmaven.javadoc.skip=true", "-Dgpg.skip=true", "-Ddocker.skip=true", "-Djib.skip=true", "-Dfrontend.skip=true",
                    "-Dskip.npm=true", "-Dskip.yarn=true", "-Dlicense.skip=true", "-Dgit-commit-id.skip=true")),
                    copy, tools.jdkFor(java), logFile, TIMEOUT);
            Parsed parsed = parse(Files.readAllLines(logFile, StandardCharsets.UTF_8));
            if (parsed.modules().isEmpty()) {
                finish(projectId, "FAILED", result.exitCode() == null ? "Timed out after 15 minutes."
                        : "Maven could not compile it: " + String.join(" | ", BuildTools.errors(logFile, 6)), 0);
                return;
            }
            store(projectId, workspace, parsed);
            finish(projectId, "DONE", result.ok() ? null : "Some modules did not compile, so they are not analysed: "
                    + String.join(" | ", BuildTools.errors(logFile, 3)), parsed.modules().size());
        } catch (Exception e) {
            log.warn("Dependency analysis of {} failed", projectId, e);
            finish(projectId, "FAILED", e.getClass().getSimpleName() + ": " + e.getMessage(), 0);
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    private void finish(long projectId, String status, String error, int modules) {
        jdbc.sql("UPDATE dependency_analysis SET status = ?, error = ?, modules = ?, finished_at = now() WHERE project_id = ?")
                .params(status, error == null ? null : error.length() > 1500 ? error.substring(0, 1500) : error, modules, projectId).update();
    }

    // ------------------------------------------------------------------------------------------------- parsing

    record Entry(String module, String finding, String coordinate, String version, String scope) {
    }

    record Parsed(Set<String> modules, List<Entry> entries) {
    }

    /** Maven's output: per module a header line, then "Used undeclared" / "Unused declared" lists of g:a:type[:classifier]:version:scope. */
    static Parsed parse(List<String> lines) {
        Set<String> modules = new LinkedHashSet<>();
        List<Entry> out = new ArrayList<>();
        String module = null;
        String section = null;
        for (String line : lines) {
            Matcher m = MODULE.matcher(line);
            if (m.find()) {
                module = m.group(1);
                modules.add(module);
                section = null;
                continue;
            }
            if (line.contains("Used undeclared dependencies found")) {
                section = "USED_UNDECLARED";
                continue;
            }
            if (line.contains("Unused declared dependencies found")) {
                section = "UNUSED_DECLARED";
                continue;
            }
            Matcher e = ENTRY.matcher(line);
            if (e.find() && section != null && module != null) {
                String[] p = e.group(1).split(":");
                if (p.length >= 5) {
                    out.add(new Entry(module, section, p[0] + ":" + p[1], p[p.length - 2], p[p.length - 1]));
                }
                continue;
            }
            if (!line.startsWith("[WARNING]    ")) {
                section = null;
            }
        }
        return new Parsed(modules, out);
    }

    // ---------------------------------------------------------------------------------------------- classifying

    private static final List<String> PROCESSORS = List.of("org.projectlombok:lombok", "org.mapstruct:mapstruct-processor",
            "org.springframework.boot:spring-boot-configuration-processor", "org.hibernate:hibernate-jpamodelgen",
            "org.hibernate.orm:hibernate-jpamodelgen", "com.google.auto.service:auto-service", "org.springframework.boot:spring-boot-autoconfigure-processor");
    private static final Pattern RUNTIME = Pattern.compile(String.join("|",
            // JDBC drivers and connection pools
            "mysql:mysql-connector-java", "com\\.mysql:mysql-connector-j", "org\\.postgresql:postgresql", "com\\.oracle\\.database\\.jdbc:.*",
            "com\\.microsoft\\.sqlserver:.*", "org\\.mariadb\\.jdbc:.*", "com\\.h2database:h2", "org\\.xerial:sqlite-jdbc", "com\\.oceanbase:.*",
            "com\\.dameng:.*", "com\\.clickhouse:.*", "ru\\.yandex\\.clickhouse:.*", "com\\.zaxxer:HikariCP", "com\\.alibaba:druid.*",
            // logging bindings and bridges
            "org\\.apache\\.logging\\.log4j:log4j-(slf4j.*|web|jcl|jul|core|to-slf4j)", "org\\.slf4j:(slf4j-(log4j12|reload4j|simple|jdk14)|jul-to-slf4j|jcl-over-slf4j|log4j-over-slf4j)",
            "ch\\.qos\\.logback:.*", "net\\.logstash\\.logback:.*",
            // native and run-time only libraries
            "io\\.netty:netty-(tcnative.*|resolver-dns-native-.*|transport-native-.*)", "org\\.aspectj:aspectjweaver",
            "com\\.fasterxml\\.jackson\\.(datatype|module):.*", "io\\.micrometer:micrometer-registry-.*",
            "org\\.flywaydb:.*", "org\\.liquibase:.*", "org\\.springframework\\.boot:spring-boot-(devtools|actuator.*|docker-compose)",
            "org\\.hibernate\\.validator:hibernate-validator", "org\\.glassfish:jakarta\\.el", "org\\.apache\\.tomcat\\.embed:.*",
            "org\\.eclipse\\.jetty:.*", "io\\.undertow:.*", "org\\.springdoc:springdoc-openapi-.*", "io\\.springfox:.*",
            // static web resources served from the jar (META-INF/resources): used by pages, never by classes
            "org\\.webjars(\\.npm|\\.bower)?:.*",
            // providers Spring Boot detects on the classpath and switches on (caches, templates, XML, metrics, tracing)
            "com\\.github\\.ben-manes\\.caffeine:.*", "org\\.ehcache:.*", "net\\.sf\\.ehcache:.*", "javax\\.cache:cache-api", "jakarta\\.cache:.*",
            "com\\.hazelcast:.*", "org\\.thymeleaf\\.extras:.*", "nz\\.net\\.ultraq\\.thymeleaf:.*", "org\\.glassfish\\.jaxb:jaxb-runtime",
            "com\\.sun\\.xml\\.bind:jaxb-impl", "org\\.hsqldb:hsqldb", "org\\.apache\\.derby:.*", "io\\.micrometer:micrometer-tracing-bridge-.*",
            "io\\.opentelemetry:opentelemetry-exporter-.*", "org\\.yaml:snakeyaml", "com\\.github\\.gavlyukovskiy:.*",
            // switched on by configuration properties: Feign HTTP clients, Sentinel rule sources, Actuator metrics
            "io\\.github\\.openfeign:feign-(okhttp|httpclient|hc5|micrometer)", "com\\.alibaba\\.csp:sentinel-datasource-.*",
            "io\\.micrometer:micrometer-core"));

    private void store(long projectId, Path workspace, Parsed parsed) {
        Map<String, String> config = configText(workspace);
        List<Entry> unused = parsed.entries().stream()
                .filter(e -> "UNUSED_DECLARED".equals(e.finding()) && !"test".equals(e.scope())).toList();
        Map<String, ChangeRiskService.JarRisk> risk = new HashMap<>();
        List<ChangeRiskService.JarRef> refs = unused.stream().map(e -> new ChangeRiskService.JarRef(e.coordinate(), e.version())).distinct().toList();
        for (int i = 0; i < refs.size(); i += 80) {
            try {
                risks.assess(projectId, refs.subList(i, Math.min(refs.size(), i + 80))).forEach(r -> risk.put(r.packageName(), r));
            } catch (RuntimeException e) {
                log.debug("Code usage check failed: {}", e.getMessage());
            }
        }
        jdbc.sql("DELETE FROM dependency_finding WHERE project_id = ?").param(projectId).update();
        for (Entry e : parsed.entries()) {
            if ("UNUSED_DECLARED".equals(e.finding()) && "test".equals(e.scope())) {
                continue; // tests were not compiled, so test dependencies always look unused
            }
            String[] c = classify(e, parsed.modules(), risk.get(e.coordinate()), config);
            jdbc.sql("""
                    INSERT INTO dependency_finding (project_id, module, coordinate, version, scope, finding, category, verdict, reason)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """).params(projectId, e.module(), e.coordinate(), e.version(), e.scope(), e.finding(), c[0], c[1], c[2]).update();
        }
    }

    /** {category, verdict, reason} */
    static String[] classify(Entry e, Set<String> ownModules, ChangeRiskService.JarRisk risk, Map<String, String> config) {
        String artifact = e.coordinate().substring(e.coordinate().indexOf(':') + 1);
        if ("USED_UNDECLARED".equals(e.finding())) {
            return new String[]{"TRANSITIVE_USED", Verdict.DECLARE.name(),
                    "Your code uses it, but it only arrives through another dependency. Declare it, so upgrading or removing that dependency cannot take it away."};
        }
        if (ownModules.contains(artifact)) {
            return new String[]{"OWN_MODULE", Verdict.CHECK.name(),
                    "One of your own modules. No compiled class here uses it - but its Spring beans, configuration or endpoints may still be needed at run time."};
        }
        if (PROCESSORS.contains(e.coordinate())) {
            return new String[]{"COMPILE_ONLY", Verdict.KEEP_CHANGE_SCOPE.name(),
                    "Used only while compiling (annotation processor). Keep it, but mark it <scope>provided</scope> or <optional>true</optional> so it is not shipped with the application."};
        }
        if (artifact.contains("-starter")) {
            return new String[]{"STARTER", Verdict.CHECK.name(),
                    "A starter: it has no classes of its own - it pulls other jars in and switches Spring Boot features on. Keep it if you use what it brings; remove it if you do not."};
        }
        if (RUNTIME.matcher(e.coordinate()).matches()) {
            return new String[]{"RUNTIME", Verdict.KEEP.name(),
                    e.coordinate().startsWith("org.webjars")
                            ? "Static web files (JavaScript / CSS) served from this jar to your pages: no Java class uses it, so Maven cannot see that it is needed."
                            : "Needed at run time (driver, logging binding, server, cache or other provider Spring Boot switches on when it is on the classpath): it is loaded by name or discovered at startup, which Maven cannot see."};
        }
        if (risk != null) {
            for (String pkg : risk.packages()) {
                for (Map.Entry<String, String> f : config.entrySet()) {
                    if (pkg.length() > 6 && f.getValue().contains(pkg)) {
                        return new String[]{"CONFIG", Verdict.KEEP.name(), "Named in your configuration (" + f.getKey() + " mentions " + pkg + "): loaded by name at run time."};
                    }
                }
            }
            if ("USED".equals(risk.usage())) {
                return new String[]{"SOURCE_IMPORT", Verdict.CHECK.name(),
                        "Maven sees no compiled use, but " + risk.files() + " of your source file(s) import it (perhaps code that is not compiled, or another module). Check before removing."};
            }
        }
        return new String[]{"UNUSED", Verdict.REMOVE.name(),
                "Probably removable: no compiled class uses it, it is not a run-time type, and your configuration does not name it. Prove it with \"Try removing it\"."};
    }

    /** Text of the configuration files that can name classes: application*.yml/properties, XML, service and auto-configuration files. */
    private static Map<String, String> configText(Path root) {
        Map<String, String> out = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(root, 12)) {
            files.filter(Files::isRegularFile)
                    .filter(p -> {
                        String s = p.toString().replace('\\', '/');
                        String n = p.getFileName().toString();
                        return s.contains("/src/main/resources/") && !s.contains("/target/")
                                && (n.endsWith(".yml") || n.endsWith(".yaml") || n.endsWith(".properties") || n.endsWith(".xml")
                                || s.contains("/META-INF/services/") || n.equals("spring.factories") || n.endsWith(".imports"));
                    })
                    .limit(2000)
                    .forEach(p -> {
                        try {
                            if (Files.size(p) < 2_000_000) {
                                out.put(root.relativize(p).toString().replace('\\', '/'), Files.readString(p, StandardCharsets.ISO_8859_1));
                            }
                        } catch (IOException ignored) {
                            // unreadable file: skipped
                        }
                    });
        } catch (IOException e) {
            return out;
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------- reading

    public Analysis get(long projectId) {
        var row = jdbc.sql("SELECT status, error, modules, started_at, finished_at FROM dependency_analysis WHERE project_id = ?").param(projectId)
                .query((rs, n) -> new Object[]{rs.getString(1), rs.getString(2), rs.getInt(3), rs.getTimestamp(4), rs.getTimestamp(5)}).optional();
        if (row.isEmpty()) {
            return new Analysis(projectId, "NOT_RUN", null, 0, null, null, List.of(), false);
        }
        Object[] r = row.get();
        List<Finding> findings = jdbc.sql("""
                        SELECT id, module, coordinate, version, scope, finding, category, verdict, reason, proof_status, proof::text
                          FROM dependency_finding WHERE project_id = ?
                         ORDER BY CASE verdict WHEN 'REMOVE' THEN 0 WHEN 'CHECK' THEN 1 WHEN 'KEEP_CHANGE_SCOPE' THEN 2 WHEN 'KEEP' THEN 3 ELSE 4 END, module, coordinate
                        """).param(projectId)
                .query((rs, n) -> {
                    String coordinate = rs.getString(3);
                    Removes rem = "UNUSED_DECLARED".equals(rs.getString(6)) ? removes(projectId, coordinate) : new Removes(List.of(), SeverityCounts.ZERO);
                    String proof = rs.getString(11);
                    return new Finding(rs.getLong(1), rs.getString(2), coordinate, rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7),
                            Verdict.valueOf(rs.getString(8)), rs.getString(9), rem.jars(), rem.vulns(), rs.getString(10),
                            proof == null ? null : json.readTree(proof));
                }).list();
        return new Analysis(projectId, (String) r[0], (String) r[1], (Integer) r[2], instant(r[3]), instant(r[4]), findings, "RUNNING".equals(r[0]));
    }

    private static Instant instant(Object t) {
        return t == null ? null : ((Timestamp) t).toInstant();
    }

    record Removes(List<String> jars, SeverityCounts vulns) {
    }

    /** Jars that reach the repository only through this dependency, and their open vulnerabilities: what removing it removes. */
    Removes removes(long projectId, String coordinate) {
        List<String> only = jdbc.sql("""
                        SELECT coordinate FROM repo_dependency WHERE project_id = ?
                         GROUP BY coordinate HAVING bool_and(coalesce(root, coordinate) = ?)
                        """).params(projectId, coordinate).query(String.class).list();
        if (only.isEmpty()) {
            return new Removes(List.of(), SeverityCounts.ZERO);
        }
        int[] c = new int[4];
        jdbc.sql("""
                        SELECT i.severity, count(*) FROM issue i JOIN software_package sp ON sp.id = i.package_id
                         WHERE i.project_id = ? AND i.status = 'OPEN' AND i.issue_type = 'DEPENDENCY' AND sp.namespace || ':' || sp.name = ANY(?)
                         GROUP BY 1
                        """).params(projectId, only.toArray(String[]::new))
                .query((rs, n) -> {
                    int idx = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW").indexOf(rs.getString(1));
                    if (idx >= 0) {
                        c[idx] = rs.getInt(2);
                    }
                    return null;
                }).list();
        return new Removes(only.stream().filter(j -> !j.equals(coordinate)).toList(), new SeverityCounts(c[0], c[1], c[2], c[3]));
    }

    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        jdbc.sql("UPDATE dependency_analysis SET status = 'FAILED', error = 'Interrupted by a restart - run it again.', finished_at = now() WHERE status = 'RUNNING'").update();
        jdbc.sql("UPDATE dependency_finding SET proof_status = 'FAILED', proof = '{\"summary\":\"Interrupted by a restart - try again.\"}'::jsonb WHERE proof_status IN ('QUEUED', 'RUNNING')").update();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
