package com.snykrewrite.dashboard.verification.application;

import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Persistence of reference app runs. */
@Repository
public class ReferenceRunStore {

    public record Run(long id, String key, String bootVersion, String container, JsonNode spec, String status,
                      String verdict, String progress, JsonNode result, String logTail, String error,
                      Instant requestedAt, Instant startedAt, Instant finishedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ReferenceRunStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    long insert(String key, String boot, String container, String specJson) {
        return jdbc.sql("INSERT INTO reference_run (ref_key, boot_version, container, spec) VALUES (?, ?, ?, ?::jsonb) RETURNING id")
                .params(key, boot, container, specJson).query(Long.class).single();
    }

    Run get(long id) {
        return jdbc.sql("SELECT * FROM reference_run WHERE id = ?").param(id).query((rs, n) -> map(rs)).optional()
                .orElseThrow(() -> new ResourceNotFoundException("Reference run", id));
    }

    Optional<Run> active(String key) {
        return jdbc.sql("SELECT * FROM reference_run WHERE ref_key = ? AND status IN ('QUEUED', 'RUNNING') ORDER BY id DESC LIMIT 1")
                .param(key).query((rs, n) -> map(rs)).optional();
    }

    Map<String, Run> latestByKey() {
        Map<String, Run> out = new LinkedHashMap<>();
        jdbc.sql("SELECT DISTINCT ON (ref_key) * FROM reference_run ORDER BY ref_key, requested_at DESC, id DESC")
                .query((rs, n) -> map(rs)).list().forEach(r -> out.put(r.key(), r));
        return out;
    }

    Map<String, Run> latestPassedByKey() {
        Map<String, Run> out = new LinkedHashMap<>();
        jdbc.sql("SELECT DISTINCT ON (ref_key) * FROM reference_run WHERE verdict = 'PASSED' ORDER BY ref_key, finished_at DESC, id DESC")
                .query((rs, n) -> map(rs)).list().forEach(r -> out.put(r.key(), r));
        return out;
    }

    void running(long id) {
        jdbc.sql("UPDATE reference_run SET status = 'RUNNING', started_at = now() WHERE id = ?").param(id).update();
    }

    void progress(long id, String text) {
        jdbc.sql("UPDATE reference_run SET progress = ? WHERE id = ?").params(text, id).update();
    }

    void finish(long id, String verdict, String resultJson, String logTail) {
        jdbc.sql("""
                        UPDATE reference_run SET status = 'COMPLETED', verdict = ?, result = ?::jsonb, log_tail = ?,
                               progress = NULL, finished_at = now() WHERE id = ?
                        """).params(verdict, resultJson, logTail, id).update();
    }

    void fail(long id, String error) {
        jdbc.sql("UPDATE reference_run SET status = 'FAILED', error = ?, progress = NULL, finished_at = now() WHERE id = ?")
                .params(error, id).update();
    }

    int failInterrupted() {
        return jdbc.sql("""
                        UPDATE reference_run SET status = 'FAILED', error = 'Interrupted by a restart of the dashboard',
                               progress = NULL, finished_at = now() WHERE status IN ('QUEUED', 'RUNNING')
                        """).update();
    }

    private Run map(ResultSet rs) throws SQLException {
        String result = rs.getString("result");
        return new Run(rs.getLong("id"), rs.getString("ref_key"), rs.getString("boot_version"), rs.getString("container"),
                json.readTree(rs.getString("spec")), rs.getString("status"), rs.getString("verdict"), rs.getString("progress"),
                result == null ? null : json.readTree(result), rs.getString("log_tail"), rs.getString("error"),
                instant(rs.getTimestamp("requested_at")), instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
