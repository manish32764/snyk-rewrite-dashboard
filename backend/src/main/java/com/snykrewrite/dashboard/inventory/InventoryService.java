package com.snykrewrite.dashboard.inventory;

import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.ArtifactVersion;
import com.snykrewrite.dashboard.upgrade.grouping.PlatformBom;
import com.snykrewrite.dashboard.verification.application.BuildTools;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The portfolio's dependency inventory: what every repository actually runs with, from {@code mvn dependency:tree},
 * with the jar that brings each one in. Answers "is this overridden version already running somewhere?" - with the
 * same Spring Boot, or under the same parent - which Snyk data cannot (it lists only vulnerable jars).
 */
@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);
    private static final String BOOT = "org.springframework.boot:spring-boot";

    public record Status(int repositories, int done, int failed, int unsupported, boolean running, Instant lastResolvedAt) {
    }

    /** One repository that runs the jar at the same release line, at least the asked version. */
    public record Usage(long projectId, String slug, String version, String bootVersion, String parent,
                        String parentVersion, String root, String rootVersion, boolean declaredDirectly) {
    }

    /** Spring Boot releases whose own BOM ships the jar at the asked line and version or newer: tested by Spring. */
    public record ShippedBy(String bootVersion, String version) {
    }

    public record Evidence(String packageName, String toVersion, List<ShippedBy> shippedBy, List<Usage> usages,
                           Usage here) {
    }

    public record JarRef(String packageName, String toVersion) {
    }

    private final JdbcClient jdbc;
    private final ProjectService projects;
    private final BuildTools tools;
    private final PlatformBom boot;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "inventory");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean();

    InventoryService(JdbcClient jdbc, ProjectService projects, BuildTools tools, PlatformBom boot) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.tools = tools;
        this.boot = boot;
    }

    // --------------------------------------------------------------------------------------------- building it

    /** Resolves every repository not resolved yet (or all with {@code refresh}), one at a time, in the background. */
    public Status refresh(boolean all) {
        if (running.compareAndSet(false, true)) {
            List<Long> ids = jdbc.sql(all ? "SELECT id FROM project ORDER BY id"
                    : "SELECT p.id FROM project p LEFT JOIN repo_inventory i ON i.project_id = p.id WHERE i.project_id IS NULL OR i.status = 'RUNNING' ORDER BY p.id")
                    .query(Long.class).list();
            executor.submit(() -> {
                try {
                    for (long id : ids) {
                        resolve(id);
                    }
                } finally {
                    running.set(false);
                    log.info("Dependency inventory finished: {} repositories", ids.size());
                }
            });
        }
        return status();
    }

    public Status status() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM project),
                               count(*) FILTER (WHERE status = 'DONE'), count(*) FILTER (WHERE status = 'FAILED'),
                               count(*) FILTER (WHERE status = 'UNSUPPORTED'), max(resolved_at)
                          FROM repo_inventory
                        """)
                .query((rs, n) -> {
                    Timestamp t = rs.getTimestamp(5);
                    return new Status(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), running.get(), t == null ? null : t.toInstant());
                }).single();
    }

    /** Resolves one repository now, on the caller's thread (used right after a repository is imported). */
    public void resolveNow(long projectId) {
        resolve(projectId);
    }

    void resolve(long projectId) {
        var project = projects.get(projectId);
        Path workspace = projects.locateWorkspace(project).orElse(null);
        if (workspace == null || !Files.exists(workspace.resolve("pom.xml"))) {
            record(projectId, "UNSUPPORTED", null, workspace == null ? "sources not found" : "not a Maven build", List.of());
            return;
        }
        jdbc.sql("""
                INSERT INTO repo_inventory (project_id, status) VALUES (?, 'RUNNING')
                ON CONFLICT (project_id) DO UPDATE SET status = 'RUNNING', resolved_at = now()
                """).param(projectId).update();
        Path dir = null;
        try {
            dir = Files.createDirectories(tools.workDir().resolve("inventory-" + projectId));
            Path tree = dir.resolve("tree.txt");
            Path logFile = dir.resolve("mvn.log");
            int java = project.getJavaRelease() == null ? 17 : Math.max(17, project.getJavaRelease());
            var run = tools.run(tools.maven(List.of("-B", "-q", "dependency:tree", "-DoutputFile=" + tree.toAbsolutePath(),
                            "-DappendOutput=true", "-Dmaven.test.skip=true", "-Denforcer.skip=true")),
                    workspace, tools.jdkFor(java), logFile, Duration.ofMinutes(6));
            List<DependencyTree.Node> nodes = Files.exists(tree)
                    ? DependencyTree.parse(Files.readAllLines(tree, StandardCharsets.UTF_8)) : List.of();
            if (nodes.isEmpty()) {
                record(projectId, "FAILED", "mvn dependency:tree", run.exitCode() == null ? "timed out"
                        : String.join(" | ", BuildTools.errors(logFile, 4)), List.of());
            } else {
                record(projectId, "DONE", "mvn dependency:tree" + (run.ok() ? "" : " (some modules failed)"), null, nodes);
            }
        } catch (Exception e) {
            record(projectId, "FAILED", null, e.getClass().getSimpleName() + ": " + e.getMessage(), List.of());
        } finally {
            BuildTools.deleteQuietly(dir);
        }
    }

    private void record(long projectId, String status, String method, String error, List<DependencyTree.Node> nodes) {
        String bootVersion = nodes.stream().filter(n -> n.coordinate().equals(BOOT)).map(DependencyTree.Node::version)
                .max(Comparator.comparing(ArtifactVersion::of)).orElse(null);
        jdbc.sql("DELETE FROM repo_dependency WHERE project_id = ?").param(projectId).update();
        for (int from = 0; from < nodes.size(); from += 400) {
            List<DependencyTree.Node> chunk = nodes.subList(from, Math.min(nodes.size(), from + 400));
            StringBuilder sql = new StringBuilder("INSERT INTO repo_dependency (project_id, module, coordinate, version, scope, depth, parent, parent_version, root, root_version) VALUES ");
            List<Object> params = new ArrayList<>();
            for (int i = 0; i < chunk.size(); i++) {
                DependencyTree.Node n = chunk.get(i);
                sql.append(i == 0 ? "" : ",").append("(?,?,?,?,?,?,?,?,?,?)");
                params.addAll(java.util.Arrays.asList(projectId, n.module(), n.coordinate(), n.version(), n.scope(), (short) n.depth(),
                        n.parent(), n.parentVersion(), n.root(), n.rootVersion()));
            }
            jdbc.sql(sql.toString()).params(params).update();
        }
        jdbc.sql("""
                INSERT INTO repo_inventory (project_id, status, method, error, entries, boot_version, resolved_at)
                VALUES (?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (project_id) DO UPDATE SET status = excluded.status, method = excluded.method, error = excluded.error,
                    entries = excluded.entries, boot_version = excluded.boot_version, resolved_at = now()
                """).params(projectId, status, method, error == null ? null : error.length() > 900 ? error.substring(0, 900) : error,
                nodes.size(), bootVersion).update();
    }

    @EventListener(ApplicationReadyEvent.class)
    void resumeInterrupted() {
        int n = jdbc.sql("SELECT count(*) FROM repo_inventory WHERE status = 'RUNNING'").query(Integer.class).single();
        if (n > 0) {
            refresh(false);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    // ---------------------------------------------------------------------------------------------- the answer

    /**
     * For each jar version a plan overrides: which Spring Boot releases ship it themselves, which other repositories
     * already run it (same release line, that version or newer) and what brings it in there, and what brings it in
     * here today.
     */
    public List<Evidence> evidence(long projectId, List<JarRef> jars) {
        List<Evidence> out = new ArrayList<>();
        List<String> lines = boot.candidatesAfter("2.0.0");
        for (JarRef j : jars) {
            ArtifactVersion target = ArtifactVersion.of(j.toVersion());
            List<ShippedBy> shipped = new ArrayList<>();
            for (String release : lines) {
                String v = boot.managedVersions(release).get(j.packageName());
                if (v != null && ArtifactVersion.of(v).sameLine(target) && ArtifactVersion.of(v).compareTo(target) >= 0) {
                    shipped.add(new ShippedBy(release, v));
                }
            }
            Map<Long, Usage> byProject = new LinkedHashMap<>();
            Usage[] here = new Usage[1];
            jdbc.sql("""
                            SELECT d.project_id, p.slug, d.version, i.boot_version, d.parent, d.parent_version, d.root, d.root_version, d.depth
                              FROM repo_dependency d
                              JOIN project p ON p.id = d.project_id
                              JOIN repo_inventory i ON i.project_id = d.project_id
                             WHERE d.coordinate = ?
                             ORDER BY d.depth
                            """)
                    .param(j.packageName())
                    .query((rs, n) -> {
                        Usage u = new Usage(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                                rs.getString(6), rs.getString(7), rs.getString(8), rs.getInt(9) == 1);
                        if (u.projectId() == projectId) {
                            if (here[0] == null) {
                                here[0] = u;
                            }
                        } else {
                            ArtifactVersion v = ArtifactVersion.of(u.version());
                            if (v.sameLine(target) && v.compareTo(target) >= 0) {
                                byProject.putIfAbsent(u.projectId(), u);
                            }
                        }
                        return u;
                    }).list();
            out.add(new Evidence(j.packageName(), j.toVersion(), shipped, List.copyOf(byProject.values()), here[0]));
        }
        return out;
    }
}
