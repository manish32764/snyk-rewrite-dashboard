package com.snykrewrite.dashboard.knowledge;

import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What other repositories learnt when they applied the same change: the team-wide memory that makes the second
 * repository on a migration cheaper than the first.
 * <p>
 * Three sources, strongest first: outcomes people recorded (worked in production / broke), sandbox builds with the
 * repository's tests and twin-app runs (matched by the step's action text, identical across repositories that take
 * the same step), and binary API checks of each jar version (matched by package and target version).
 */
@Service
public class KnowledgeService {

    public enum Outcome { WORKS, BREAKS }

    /** One repository's experience with a step. */
    public record PeerOutcome(Long outcomeId, long projectId, String slug, String source, Outcome outcome, String detail,
                              String bootVersion, Integer javaRelease, Instant at) {
    }

    /** Binary checks of one jar version in other repositories. */
    public record JarPeers(String packageName, String toVersion, int compatible, int review, int breaking,
                           List<String> breakingIn) {
    }

    public record StepPeers(String action, List<PeerOutcome> outcomes, List<JarPeers> jars) {
    }

    public record JarRef(String packageName, String toVersion) {
    }

    public record StepRef(String action, List<JarRef> jars) {
    }

    public record Record(String stepAction, String packageName, String toVersion, Outcome outcome, String detail) {
    }

    private final JdbcClient jdbc;

    KnowledgeService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** For each step: what other repositories experienced. {@code includeSelf} adds this repository's own records. */
    public List<StepPeers> peers(long projectId, List<StepRef> steps, boolean includeSelf) {
        List<String> actions = steps.stream().map(StepRef::action).distinct().toList();
        Map<String, List<PeerOutcome>> byAction = new LinkedHashMap<>();
        if (!actions.isEmpty()) {
            String[] arr = actions.toArray(String[]::new);
            jdbc.sql("""
                            SELECT * FROM (
                            SELECT o.id, o.project_id, p.slug, 'MANUAL' AS source, o.outcome, o.detail, o.boot_version,
                                   o.java_release, o.recorded_at AS at, o.step_action
                              FROM upgrade_outcome o JOIN project p ON p.id = o.project_id
                             WHERE o.step_action = ANY(?) AND (o.project_id <> ? OR ?)
                            UNION ALL
                            SELECT NULL, v.project_id, p.slug, v.kind, CASE v.verdict WHEN 'PASSED' THEN 'WORKS' ELSE 'BREAKS' END,
                                   v.result ->> 'summary', p.target_boot_version, p.target_java_release, v.finished_at, v.step_action
                              FROM verification_run v JOIN project p ON p.id = v.project_id
                             WHERE v.status = 'COMPLETED' AND v.verdict IN ('PASSED', 'FAILED')
                               AND v.step_action = ANY(?) AND (v.project_id <> ? OR ?)
                            ) x ORDER BY at DESC NULLS LAST
                            """)
                    .params(arr, projectId, includeSelf, arr, projectId, includeSelf)
                    .query((rs, n) -> {
                        Timestamp at = rs.getTimestamp(9);
                        PeerOutcome o = new PeerOutcome((Long) rs.getObject(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                                Outcome.valueOf(rs.getString(5)), rs.getString(6), rs.getString(7),
                                rs.getObject(8) == null ? null : rs.getInt(8), at == null ? null : at.toInstant());
                        byAction.computeIfAbsent(rs.getString(10), k -> new ArrayList<>()).add(o);
                        return o;
                    }).list();
        }
        Map<String, JarPeers> jars = jarPeers(projectId, steps.stream().flatMap(s -> s.jars().stream()).distinct().toList());
        return steps.stream().map(s -> new StepPeers(s.action(), byAction.getOrDefault(s.action(), List.of()),
                s.jars().stream().map(j -> jars.get(j.packageName() + "|" + j.toVersion())).filter(j -> j != null).toList())).toList();
    }

    private Map<String, JarPeers> jarPeers(long projectId, List<JarRef> jars) {
        Map<String, JarPeers> out = new LinkedHashMap<>();
        if (jars.isEmpty()) {
            return out;
        }
        String[] keys = jars.stream().map(j -> j.packageName() + "|" + j.toVersion()).toArray(String[]::new);
        // The latest completed check per repository and jar version.
        jdbc.sql("""
                        SELECT key, count(*) FILTER (WHERE verdict = 'COMPATIBLE'), count(*) FILTER (WHERE verdict = 'REVIEW'),
                               count(*) FILTER (WHERE verdict = 'BREAKING'),
                               (array_agg(slug ORDER BY slug) FILTER (WHERE verdict = 'BREAKING'))[1:5]
                          FROM (SELECT DISTINCT ON (a.project_id, sp.id, a.to_version)
                                       sp.namespace || ':' || sp.name || '|' || a.to_version AS key, a.verdict, p.slug
                                  FROM compatibility_analysis a
                                  JOIN software_package sp ON sp.id = a.package_id
                                  JOIN project p ON p.id = a.project_id
                                 WHERE a.status = 'COMPLETED' AND a.project_id <> ?
                                   AND sp.namespace || ':' || sp.name || '|' || a.to_version = ANY(?)
                                 ORDER BY a.project_id, sp.id, a.to_version, a.completed_at DESC) latest
                         GROUP BY key
                        """)
                .params(projectId, keys)
                .query((rs, n) -> {
                    String key = rs.getString(1);
                    java.sql.Array a = rs.getArray(5);
                    List<String> repos = a == null ? List.of() : List.of((String[]) a.getArray());
                    int bar = key.lastIndexOf('|');
                    out.put(key, new JarPeers(key.substring(0, bar), key.substring(bar + 1), rs.getInt(2), rs.getInt(3), rs.getInt(4), repos));
                    return key;
                }).list();
        return out;
    }

    public long record(long projectId, Record r) {
        return jdbc.sql("""
                        INSERT INTO upgrade_outcome (project_id, step_action, package_name, to_version, boot_version, java_release, outcome, detail)
                        SELECT id, ?, ?, ?, target_boot_version, coalesce(target_java_release, java_release), ?, ? FROM project WHERE id = ?
                        RETURNING id
                        """)
                .params(r.stepAction(), r.packageName(), r.toVersion(), r.outcome().name(), r.detail(), projectId)
                .query(Long.class).optional().orElseThrow(() -> new ResourceNotFoundException("Project", projectId));
    }

    public void delete(long outcomeId) {
        jdbc.sql("DELETE FROM upgrade_outcome WHERE id = ?").param(outcomeId).update();
    }

    /** Every recorded outcome, newest first: the portfolio's learning log. */
    public List<PeerOutcome> recent(int limit) {
        return jdbc.sql("""
                        SELECT o.id, o.project_id, p.slug, o.outcome, o.step_action || coalesce(': ' || o.detail, ''),
                               o.boot_version, o.java_release, o.recorded_at
                          FROM upgrade_outcome o JOIN project p ON p.id = o.project_id ORDER BY o.recorded_at DESC LIMIT ?
                        """).param(limit)
                .query((rs, n) -> new PeerOutcome(rs.getLong(1), rs.getLong(2), rs.getString(3), "MANUAL",
                        Outcome.valueOf(rs.getString(4)), rs.getString(5), rs.getString(6),
                        rs.getObject(7) == null ? null : rs.getInt(7), rs.getTimestamp(8).toInstant())).list();
    }
}
