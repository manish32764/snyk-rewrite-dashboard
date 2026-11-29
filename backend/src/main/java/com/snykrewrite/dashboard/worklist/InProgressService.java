package com.snykrewrite.dashboard.worklist;

import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * Use case: "which repositories are we working on, and how are they doing?" Marking a repository stores a baseline
 * of its open vulnerabilities; the board shows today's numbers against it, plus what has already been proven
 * (Claude review, twin checks, sandbox builds) and tracked-plan progress.
 */
@Service
public class InProgressService {

    private static final int MAX_NOTE = 500;

    private final JdbcClient jdbc;
    private final ProjectService projects;

    InProgressService(JdbcClient jdbc, ProjectService projects) {
        this.jdbc = jdbc;
        this.projects = projects;
    }

    /** The light list used to flag repositories anywhere in the UI. */
    public record Mark(long projectId, String slug, String note, Instant startedAt) {
    }

    public record Review(long id, String status, String risk, int accepted, int adjusted, int other, Instant requestedAt) {
    }

    /** Latest run of each kind per step, counted by outcome. */
    public record Proofs(int passed, int failed, int inconclusive, int running) {
    }

    public record PlanProgress(int done, int total) {
    }

    public record Card(long projectId, String slug, String note, Instant startedAt, String buildTool, Integer javaRelease,
                       SeverityCounts baseline, SeverityCounts open, int fixedSince, int newSince, Instant lastScannedAt,
                       Review review, Proofs proofs, PlanProgress plan) {
    }

    public List<Mark> marks() {
        return jdbc.sql("""
                        SELECT w.project_id, p.slug, w.note, w.started_at FROM repository_in_progress w
                        JOIN project p ON p.id = w.project_id ORDER BY w.started_at DESC
                        """)
                .query((rs, n) -> new Mark(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()))
                .list();
    }

    /** Starts tracking a repository (capturing the baseline once) or updates its note. */
    @Transactional
    public void mark(long projectId, String note) {
        projects.get(projectId);
        String clean = note == null || note.isBlank() ? null : note.strip();
        if (clean != null && clean.length() > MAX_NOTE) {
            clean = clean.substring(0, MAX_NOTE);
        }
        jdbc.sql("""
                        INSERT INTO repository_in_progress (project_id, note, baseline_critical, baseline_high, baseline_medium, baseline_low)
                        SELECT project_id, :note, open_critical, open_high, open_medium, open_low
                        FROM project_risk_summary WHERE project_id = :id
                        ON CONFLICT (project_id) DO UPDATE SET note = excluded.note
                        """)
                .param("id", projectId)
                .param("note", clean, java.sql.Types.VARCHAR)
                .update();
    }

    @Transactional
    public void unmark(long projectId) {
        if (jdbc.sql("DELETE FROM repository_in_progress WHERE project_id = ?").param(projectId).update() == 0) {
            throw new ResourceNotFoundException("In-progress repository", projectId);
        }
    }

    @Transactional(readOnly = true)
    public List<Card> board() {
        return jdbc.sql("""
                        SELECT w.*, s.slug, s.build_tool, s.java_release, s.open_critical, s.open_high, s.open_medium,
                               s.open_low, s.last_scanned_at,
                               (SELECT count(*) FROM issue i WHERE i.project_id = w.project_id AND i.status = 'RESOLVED'
                                  AND i.resolved_at >= w.started_at) AS fixed_since,
                               (SELECT count(*) FROM issue i WHERE i.project_id = w.project_id AND i.status = 'OPEN'
                                  AND i.first_seen_at >= w.started_at) AS new_since
                        FROM repository_in_progress w
                        JOIN project_risk_summary s ON s.project_id = w.project_id
                        ORDER BY w.started_at DESC
                        """)
                .query((rs, n) -> card(rs))
                .list();
    }

    private Card card(ResultSet rs) throws SQLException {
        long id = rs.getLong("project_id");
        Timestamp scanned = rs.getTimestamp("last_scanned_at");
        return new Card(id, rs.getString("slug"), rs.getString("note"), rs.getTimestamp("started_at").toInstant(),
                rs.getString("build_tool"), (Integer) (rs.getObject("java_release") == null ? null : rs.getInt("java_release")),
                new SeverityCounts(rs.getInt("baseline_critical"), rs.getInt("baseline_high"), rs.getInt("baseline_medium"), rs.getInt("baseline_low")),
                new SeverityCounts(rs.getInt("open_critical"), rs.getInt("open_high"), rs.getInt("open_medium"), rs.getInt("open_low")),
                rs.getInt("fixed_since"), rs.getInt("new_since"), scanned == null ? null : scanned.toInstant(),
                latestReview(id), proofs(id), planProgress(id));
    }

    private Review latestReview(long projectId) {
        return jdbc.sql("""
                        SELECT r.id, r.status, r.decisions ->> 'overallRisk' AS risk, r.requested_at,
                               (SELECT count(*) FROM jsonb_array_elements(coalesce(r.decisions -> 'steps', '[]'::jsonb)) d
                                 WHERE d ->> 'decision' = 'ACCEPT') AS accepted,
                               (SELECT count(*) FROM jsonb_array_elements(coalesce(r.decisions -> 'steps', '[]'::jsonb)) d
                                 WHERE d ->> 'decision' = 'ADJUST') AS adjusted,
                               (SELECT count(*) FROM jsonb_array_elements(coalesce(r.decisions -> 'steps', '[]'::jsonb)) d
                                 WHERE d ->> 'decision' NOT IN ('ACCEPT', 'ADJUST')) AS other
                        FROM advisor_review r WHERE r.project_id = ?
                        ORDER BY r.requested_at DESC, r.id DESC LIMIT 1
                        """)
                .param(projectId)
                .query((rs, n) -> new Review(rs.getLong("id"), rs.getString("status"), rs.getString("risk"), rs.getInt("accepted"),
                        rs.getInt("adjusted"), rs.getInt("other"), rs.getTimestamp("requested_at").toInstant()))
                .optional().orElse(null);
    }

    private Proofs proofs(long projectId) {
        return jdbc.sql("""
                        WITH latest AS (
                            SELECT DISTINCT ON (group_id, kind) status, verdict FROM verification_run
                            WHERE project_id = ? ORDER BY group_id, kind, requested_at DESC, id DESC)
                        SELECT count(*) FILTER (WHERE verdict = 'PASSED') AS passed,
                               count(*) FILTER (WHERE verdict = 'FAILED' OR status = 'FAILED') AS failed,
                               count(*) FILTER (WHERE verdict = 'INCONCLUSIVE') AS inconclusive,
                               count(*) FILTER (WHERE status IN ('QUEUED', 'RUNNING')) AS running
                        FROM latest
                        """)
                .param(projectId)
                .query((rs, n) -> new Proofs(rs.getInt("passed"), rs.getInt("failed"), rs.getInt("inconclusive"), rs.getInt("running")))
                .single();
    }

    /** Items of active tracked plans that belong to this repository; null when no active plan covers it. */
    private PlanProgress planProgress(long projectId) {
        PlanProgress p = jdbc.sql("""
                        SELECT count(*) FILTER (WHERE i.status IN ('DONE', 'SKIPPED')) AS done, count(*) AS total
                        FROM remediation_plan_item i JOIN remediation_plan r ON r.id = i.plan_id
                        WHERE i.project_id = ? AND r.status = 'ACTIVE'
                        """)
                .param(projectId)
                .query((rs, n) -> new PlanProgress(rs.getInt("done"), rs.getInt("total")))
                .single();
        return p.total() == 0 ? null : p;
    }
}
