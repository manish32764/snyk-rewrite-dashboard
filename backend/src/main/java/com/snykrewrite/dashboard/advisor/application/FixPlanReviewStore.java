package com.snykrewrite.dashboard.advisor.application;

import com.snykrewrite.dashboard.advisor.application.FixPlanReviewPrompt.Scope;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence of Claude reviews (plain JDBC: a review is a document written a few times and read as a whole). */
@Repository
public class FixPlanReviewStore {

    /**
     * @param steps     the numbered steps sent to Claude ({@code [{step, groupId, action}]})
     * @param decisions Claude's structured verdict, null when it did not return a valid block
     */
    public record Review(long id, long projectId, String scope, String status, String model, JsonNode steps,
                         String reportMarkdown, JsonNode decisions, Double costUsd, Long durationMs, Integer turns,
                         String error, Instant requestedAt, Instant startedAt, Instant finishedAt, String progress,
                         JsonNode evidence) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    FixPlanReviewStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    long insert(long projectId, Scope scope, String prompt, String stepsJson) {
        return jdbc.sql("""
                        INSERT INTO advisor_review (project_id, scope, prompt, steps)
                        VALUES (?, ?, ?, ?::jsonb) RETURNING id
                        """)
                .params(projectId, scope.name(), prompt, stepsJson)
                .query(Long.class).single();
    }

    Review get(long id) {
        return jdbc.sql("SELECT * FROM advisor_review WHERE id = ?").param(id).query((rs, n) -> map(rs))
                .optional().orElseThrow(() -> new ResourceNotFoundException("Review", id));
    }

    List<Review> list(long projectId) {
        return jdbc.sql("SELECT * FROM advisor_review WHERE project_id = ? ORDER BY requested_at DESC, id DESC LIMIT 20")
                .param(projectId).query((rs, n) -> map(rs)).list();
    }

    Optional<Review> active(long projectId) {
        return jdbc.sql("SELECT * FROM advisor_review WHERE project_id = ? AND status IN ('QUEUED', 'RUNNING') ORDER BY id DESC LIMIT 1")
                .param(projectId).query((rs, n) -> map(rs)).optional();
    }

    void progress(long id, String text) {
        jdbc.sql("UPDATE advisor_review SET progress = ? WHERE id = ?").params(text, id).update();
    }

    void evidence(long id, String evidenceJson) {
        jdbc.sql("UPDATE advisor_review SET evidence = ?::jsonb WHERE id = ?").params(evidenceJson, id).update();
    }

    void prompt(long id, String prompt, String stepsJson) {
        jdbc.sql("UPDATE advisor_review SET prompt = ?, steps = ?::jsonb WHERE id = ?").params(prompt, stepsJson, id).update();
    }

    void markRunning(long id) {
        jdbc.sql("UPDATE advisor_review SET status = 'RUNNING', started_at = now() WHERE id = ?").param(id).update();
    }

    void complete(long id, String markdown, String decisionsJson, CodeAgent.Run run) {
        jdbc.sql("""
                        UPDATE advisor_review SET status = 'COMPLETED', report_markdown = ?, decisions = ?::jsonb, model = ?,
                               cost_usd = ?, duration_ms = ?, num_turns = ?, finished_at = now()
                        WHERE id = ?
                        """)
                .params(markdown, decisionsJson, run.model(), run.costUsd(), run.durationMs(), run.turns(), id)
                .update();
    }

    void fail(long id, String error, CodeAgent.Run run) {
        jdbc.sql("""
                        UPDATE advisor_review SET status = 'FAILED', error = ?, model = ?, cost_usd = ?, duration_ms = ?,
                               num_turns = ?, finished_at = now()
                        WHERE id = ?
                        """)
                .params(error == null || error.isBlank() ? "Unknown error" : error,
                        run == null ? null : run.model(), run == null ? null : run.costUsd(),
                        run == null ? null : run.durationMs(), run == null ? null : run.turns(), id)
                .update();
    }

    int failInterrupted() {
        return jdbc.sql("""
                        UPDATE advisor_review SET status = 'FAILED', error = 'Interrupted by a restart of the dashboard', finished_at = now()
                        WHERE status IN ('QUEUED', 'RUNNING')
                        """).update();
    }

    private Review map(ResultSet rs) throws SQLException {
        BigDecimal cost = rs.getBigDecimal("cost_usd");
        return new Review(rs.getLong("id"), rs.getLong("project_id"), rs.getString("scope"), rs.getString("status"),
                rs.getString("model"), tree(rs.getString("steps")), rs.getString("report_markdown"),
                tree(rs.getString("decisions")), cost == null ? null : cost.doubleValue(),
                (Long) rs.getObject("duration_ms"), (Integer) rs.getObject("num_turns"), rs.getString("error"),
                instant(rs.getTimestamp("requested_at")), instant(rs.getTimestamp("started_at")),
                instant(rs.getTimestamp("finished_at")), rs.getString("progress"), tree(rs.getString("evidence")));
    }

    private JsonNode tree(String raw) {
        return raw == null ? null : json.readTree(raw);
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
