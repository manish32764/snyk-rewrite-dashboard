package com.snykrewrite.dashboard.compatibility.application;

import com.snykrewrite.dashboard.compatibility.domain.FindingDraft;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/** Findings are append-only children of an analysis; batch JDBC keeps a 500-finding analysis to one round trip. */
@Repository
class CompatibilityFindingStore {

    private final JdbcTemplate jdbc;
    private final JdbcClient client;
    private final JsonMapper json;

    CompatibilityFindingStore(JdbcTemplate jdbc, JdbcClient client, JsonMapper json) {
        this.jdbc = jdbc;
        this.client = client;
        this.json = json;
    }

    record StoredFinding(long id, String kind, String severity, String symbol, String detail, String location,
                         Map<String, Object> evidence) {
    }

    void saveAll(long analysisId, List<FindingDraft> findings) {
        jdbc.batchUpdate("""
                INSERT INTO compatibility_finding (analysis_id, kind, severity, symbol, detail, location, evidence)
                VALUES (?, ?, ?, ?, ?, ?, ?::jsonb)
                """, findings, 500, (ps, f) -> {
            ps.setLong(1, analysisId);
            ps.setString(2, f.kind().name());
            ps.setString(3, f.severity().name());
            ps.setString(4, f.symbol());
            ps.setString(5, f.detail());
            ps.setString(6, f.location());
            ps.setString(7, json.writeValueAsString(f.evidence()));
        });
    }

    @SuppressWarnings("unchecked")
    List<StoredFinding> findByAnalysis(long analysisId) {
        return client.sql("""
                        SELECT id, kind, severity, symbol, detail, location, evidence::text AS evidence
                        FROM compatibility_finding WHERE analysis_id = ?
                        ORDER BY CASE severity WHEN 'BLOCKER' THEN 0 WHEN 'MAJOR' THEN 1 WHEN 'MINOR' THEN 2 ELSE 3 END, id
                        """)
                .param(analysisId)
                .query((rs, n) -> new StoredFinding(rs.getLong("id"), rs.getString("kind"), rs.getString("severity"),
                        rs.getString("symbol"), rs.getString("detail"), rs.getString("location"),
                        json.readValue(rs.getString("evidence"), Map.class)))
                .list();
    }
}
