package com.snykrewrite.dashboard.verification.application;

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

/** Persistence of verification runs. */
@Repository
public class VerificationStore {

    public record Run(long id, long projectId, String groupId, String stepAction, String kind, String status,
                      String verdict, String progress, JsonNode result, String logTail, String error, Double costUsd,
                      Instant requestedAt, Instant startedAt, Instant finishedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    VerificationStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    long insert(long projectId, String groupId, String action, String kind) {
        return jdbc.sql("INSERT INTO verification_run (project_id, group_id, step_action, kind) VALUES (?, ?, ?, ?) RETURNING id")
                .params(projectId, groupId, action, kind).query(Long.class).single();
    }

    Run get(long id) {
        return jdbc.sql("SELECT * FROM verification_run WHERE id = ?").param(id).query((rs, n) -> map(rs)).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Verification", id));
    }

    List<Run> list(long projectId) {
        return jdbc.sql("SELECT * FROM verification_run WHERE project_id = ? ORDER BY requested_at DESC, id DESC LIMIT 100")
                .param(projectId).query((rs, n) -> map(rs)).list();
    }

    Optional<Run> active(long projectId, String groupId, String kind) {
        return jdbc.sql("""
                        SELECT * FROM verification_run WHERE project_id = ? AND group_id = ? AND kind = ?
                          AND status IN ('QUEUED', 'RUNNING') ORDER BY id DESC LIMIT 1
                        """).params(projectId, groupId, kind).query((rs, n) -> map(rs)).optional();
    }

    void running(long id) {
        jdbc.sql("UPDATE verification_run SET status = 'RUNNING', started_at = now() WHERE id = ?").param(id).update();
    }

    void progress(long id, String text) {
        jdbc.sql("UPDATE verification_run SET progress = ? WHERE id = ?").params(text, id).update();
    }

    void finish(long id, String verdict, String resultJson, String logTail, Double cost) {
        jdbc.sql("""
                        UPDATE verification_run SET status = 'COMPLETED', verdict = ?, result = ?::jsonb, log_tail = ?, cost_usd = ?,
                               progress = NULL, finished_at = now() WHERE id = ?
                        """).params(verdict, resultJson, logTail, cost, id).update();
    }

    void fail(long id, String error, String logTail) {
        jdbc.sql("""
                        UPDATE verification_run SET status = 'FAILED', error = ?, log_tail = ?, progress = NULL, finished_at = now()
                        WHERE id = ?
                        """).params(error == null || error.isBlank() ? "Unknown error" : error, logTail, id).update();
    }

    int failInterrupted() {
        return jdbc.sql("""
                        UPDATE verification_run SET status = 'FAILED', error = 'Interrupted by a restart of the dashboard',
                               progress = NULL, finished_at = now() WHERE status IN ('QUEUED', 'RUNNING')
                        """).update();
    }

    private Run map(ResultSet rs) throws SQLException {
        BigDecimal cost = rs.getBigDecimal("cost_usd");
        String result = rs.getString("result");
        return new Run(rs.getLong("id"), rs.getLong("project_id"), rs.getString("group_id"), rs.getString("step_action"),
                rs.getString("kind"), rs.getString("status"), rs.getString("verdict"), rs.getString("progress"),
                result == null ? null : json.readTree(result), rs.getString("log_tail"), rs.getString("error"),
                cost == null ? null : cost.doubleValue(), instant(rs.getTimestamp("requested_at")),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
