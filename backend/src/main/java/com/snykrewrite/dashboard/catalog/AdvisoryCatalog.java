package com.snykrewrite.dashboard.catalog;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Upserts the deduplicated advisory catalogue; the latest report wins for mutable attributes. */
@Repository
public class AdvisoryCatalog {

    private final JdbcTemplate jdbc;

    public AdvisoryCatalog(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Long> upsert(Collection<AdvisoryDraft> drafts) {
        Map<String, AdvisoryDraft> distinct = new LinkedHashMap<>();
        drafts.forEach(d -> distinct.putIfAbsent(d.externalId(), d));
        if (distinct.isEmpty()) {
            return Map.of();
        }
        List<AdvisoryDraft> rows = List.copyOf(distinct.values());
        jdbc.batchUpdate("""
                INSERT INTO advisory (external_id, title, severity, cvss_score, cve_ids, cwe_ids, reference_url)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_advisory_external_id DO UPDATE
                   SET title = EXCLUDED.title,
                       severity = EXCLUDED.severity,
                       cvss_score = COALESCE(EXCLUDED.cvss_score, advisory.cvss_score),
                       cve_ids = EXCLUDED.cve_ids,
                       cwe_ids = EXCLUDED.cwe_ids,
                       reference_url = COALESCE(EXCLUDED.reference_url, advisory.reference_url),
                       updated_at = now()
                 WHERE (advisory.title, advisory.severity, advisory.cve_ids)
                       IS DISTINCT FROM (EXCLUDED.title, EXCLUDED.severity, EXCLUDED.cve_ids)
                """, rows, 500, (ps, d) -> {
            ps.setString(1, d.externalId());
            ps.setString(2, d.title());
            ps.setString(3, d.severity().name());
            if (d.cvssScore() == null) {
                ps.setNull(4, Types.NUMERIC);
            } else {
                ps.setBigDecimal(4, java.math.BigDecimal.valueOf(d.cvssScore()).setScale(1, java.math.RoundingMode.HALF_UP));
            }
            ps.setArray(5, ps.getConnection().createArrayOf("text", d.cveIds().toArray()));
            ps.setArray(6, ps.getConnection().createArrayOf("text", d.cweIds().toArray()));
            ps.setString(7, d.referenceUrl());
        });
        Map<String, Long> ids = new HashMap<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement("SELECT id, external_id FROM advisory WHERE external_id = ANY (?)");
            ps.setArray(1, con.createArrayOf("text", distinct.keySet().toArray()));
            return ps;
        }, rs -> {
            ids.put(rs.getString(2), rs.getLong(1));
        });
        return ids;
    }
}
