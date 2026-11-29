package com.snykrewrite.dashboard.upgrade.application;

import com.snykrewrite.dashboard.compatibility.workspace.BuildDescriptorReader;
import com.snykrewrite.dashboard.project.application.ProjectService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * The Java release each repository compiles for: set by a user, else seen by a compatibility analysis, else read
 * once from the repository's build files (and remembered on the project).
 */
@Component
public class ProjectJavaLevels {

    private static final Logger log = LoggerFactory.getLogger(ProjectJavaLevels.class);

    public record JavaLevel(Integer release, String source) {
        static final JavaLevel UNKNOWN = new JavaLevel(null, null);
    }

    private final JdbcClient jdbc;
    private final ProjectService projects;
    private final BuildDescriptorReader buildReader;
    private final Set<Long> undetectable = ConcurrentHashMap.newKeySet();

    ProjectJavaLevels(JdbcClient jdbc, ProjectService projects, BuildDescriptorReader buildReader) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.buildReader = buildReader;
    }

    public Map<Long, JavaLevel> of(List<Long> projectIds) {
        record Row(long id, Integer configured, Integer analysed) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT p.id, p.java_release,
                               (SELECT max(a.project_java_release) FROM compatibility_analysis a WHERE a.project_id = p.id) AS analysed
                        FROM project p
                        WHERE cardinality(:ids::bigint[]) = 0 OR p.id = ANY (:ids::bigint[])
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query((rs, n) -> new Row(rs.getLong(1), (Integer) rs.getObject(2), (Integer) rs.getObject(3)))
                .list();
        Map<Long, JavaLevel> out = new ConcurrentHashMap<>();
        List<Row> toDetect = rows.stream().filter(r -> r.configured() == null && r.analysed() == null && !undetectable.contains(r.id())).toList();
        rows.forEach(r -> {
            if (r.configured() != null) {
                out.put(r.id(), new JavaLevel(r.configured(), "build files"));
            } else if (r.analysed() != null) {
                out.put(r.id(), new JavaLevel(r.analysed(), "compatibility analysis"));
            }
        });
        if (!toDetect.isEmpty()) {
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                toDetect.forEach(r -> executor.submit(() -> detect(r.id()).ifPresentOrElse(
                        release -> out.put(r.id(), new JavaLevel(release, "build files")),
                        () -> undetectable.add(r.id()))));
            }
        }
        Map<Long, JavaLevel> result = new HashMap<>();
        rows.forEach(r -> result.put(r.id(), out.getOrDefault(r.id(), JavaLevel.UNKNOWN)));
        return result;
    }

    private java.util.Optional<Integer> detect(long projectId) {
        try {
            var project = projects.get(projectId);
            return projects.locateWorkspace(project)
                    .flatMap(ws -> {
                        var min = buildReader.read(ws).minimumJavaRelease();
                        return min.isPresent() ? java.util.Optional.of(min.getAsInt()) : java.util.Optional.<Integer>empty();
                    })
                    .map(release -> {
                        projects.recordDetectedJavaRelease(projectId, release);
                        return release;
                    });
        } catch (RuntimeException e) {
            log.debug("Java level of project {} not detected: {}", projectId, e.getMessage());
            return java.util.Optional.empty();
        }
    }
}
