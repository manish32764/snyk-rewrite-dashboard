package com.snykrewrite.dashboard.findings.infrastructure;

import com.snykrewrite.dashboard.catalog.AdvisoryCatalog;
import com.snykrewrite.dashboard.catalog.AdvisoryDraft;
import com.snykrewrite.dashboard.catalog.PackageCatalog;
import com.snykrewrite.dashboard.findings.domain.IssueFingerprint;
import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.findings.domain.SnapshotCommand;
import com.snykrewrite.dashboard.findings.domain.SnapshotOutcome;
import com.snykrewrite.dashboard.findings.domain.SnapshotWriter;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Set-based reconciliation. Findings are bulk-loaded into a transaction-scoped staging table, then four SQL
 * statements do the work: upsert issues, append observations, resolve what disappeared, roll up counts.
 * This keeps a 15,000-finding portfolio upload to a handful of round trips instead of one per row.
 */
@Repository
class JdbcSnapshotWriter implements SnapshotWriter {

    private static final int BATCH = 1_000;

    private final JdbcTemplate jdbc;
    private final JdbcClient client;
    private final PackageCatalog packages;
    private final AdvisoryCatalog advisories;

    JdbcSnapshotWriter(JdbcTemplate jdbc, JdbcClient client, PackageCatalog packages, AdvisoryCatalog advisories) {
        this.jdbc = jdbc;
        this.client = client;
        this.packages = packages;
        this.advisories = advisories;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SnapshotOutcome record(SnapshotCommand cmd) {
        List<StagedFinding> staged = stage(deduplicate(cmd.findings()));
        Timestamp scannedAt = Timestamp.from(cmd.scannedAt());

        long snapshotId = client.sql("""
                        INSERT INTO scan_snapshot (project_id, report_upload_id, scanned_at, covers_dependencies, covers_code)
                        VALUES (?, ?, ?, ?, ?) RETURNING id
                        """)
                .params(cmd.projectId(), cmd.reportUploadId(), scannedAt, cmd.coversDependencies(), cmd.coversCode())
                .query(Long.class).single();

        loadStagingTable(staged);

        int newIssues = count("""
                SELECT count(*) FROM stage_finding s
                WHERE NOT EXISTS (SELECT 1 FROM issue i WHERE i.project_id = ? AND i.fingerprint = s.fingerprint)
                """, cmd.projectId());
        int reopened = count("""
                SELECT count(*) FROM stage_finding s
                JOIN issue i ON i.project_id = ? AND i.fingerprint = s.fingerprint AND i.status = 'RESOLVED'
                WHERE i.last_seen_at <= ?
                """, cmd.projectId(), scannedAt);

        client.sql("""
                INSERT INTO issue (project_id, issue_type, fingerprint, module, severity, title, advisory_id, package_id,
                                   rule_id, file_path, line_number, status, first_seen_snapshot_id, last_seen_snapshot_id,
                                   first_seen_at, last_seen_at)
                SELECT :project, issue_type, fingerprint, module, severity, title, advisory_id, package_id,
                       rule_id, file_path, line_number, 'OPEN', :snapshot, :snapshot, :scannedAt, :scannedAt
                FROM stage_finding
                ON CONFLICT ON CONSTRAINT uq_issue_project_fingerprint DO UPDATE
                   SET severity = EXCLUDED.severity,
                       title = EXCLUDED.title,
                       advisory_id = COALESCE(EXCLUDED.advisory_id, issue.advisory_id),
                       last_seen_snapshot_id = EXCLUDED.last_seen_snapshot_id,
                       last_seen_at = EXCLUDED.last_seen_at,
                       status = CASE WHEN issue.status = 'IGNORED' THEN 'IGNORED' ELSE 'OPEN' END,
                       resolved_at = NULL,
                       row_version = issue.row_version + 1
                 WHERE issue.last_seen_at <= EXCLUDED.last_seen_at
                """)
                .param("project", cmd.projectId())
                .param("snapshot", snapshotId)
                .param("scannedAt", scannedAt)
                .update();

        client.sql("""
                INSERT INTO issue_observation (snapshot_id, issue_id, installed_version, recommended_version,
                                               fixed_versions, is_direct, introduced_through, upgrade_path)
                SELECT :snapshot, i.id, s.installed_version, s.recommended_version, s.fixed_versions, s.is_direct,
                       s.introduced_through, s.upgrade_path
                FROM stage_finding s
                JOIN issue i ON i.project_id = :project AND i.fingerprint = s.fingerprint
                ON CONFLICT DO NOTHING
                """)
                .param("snapshot", snapshotId)
                .param("project", cmd.projectId())
                .update();

        int resolved = resolveMissing(cmd, scannedAt);
        SeverityCounts observed = SeverityCounts.of(staged.stream().map(s -> s.finding().severity()).toList());

        client.sql("""
                UPDATE scan_snapshot
                   SET critical_count = ?, high_count = ?, medium_count = ?, low_count = ?,
                       new_count = ?, reopened_count = ?, resolved_count = ?
                 WHERE id = ?
                """)
                .params(observed.critical(), observed.high(), observed.medium(), observed.low(),
                        newIssues, reopened, resolved, snapshotId)
                .update();

        jdbc.execute("DROP TABLE IF EXISTS stage_finding");
        return new SnapshotOutcome(snapshotId, observed, newIssues, reopened, resolved);
    }

    /**
     * An open issue of a type this report covers, last seen before this scan and absent from it, is resolved.
     * Reports older than the issue's last sighting never resolve it (out-of-order uploads are safe).
     */
    private int resolveMissing(SnapshotCommand cmd, Timestamp scannedAt) {
        List<String> types = new ArrayList<>();
        if (cmd.coversDependencies()) {
            types.add(IssueType.DEPENDENCY.name());
        }
        if (cmd.coversCode()) {
            types.add(IssueType.CODE.name());
        }
        if (types.isEmpty()) {
            return 0;
        }
        return jdbc.update(con -> {
            var ps = con.prepareStatement("""
                    UPDATE issue SET status = 'RESOLVED', resolved_at = ?, row_version = row_version + 1
                     WHERE project_id = ?
                       AND status = 'OPEN'
                       AND issue_type = ANY (?)
                       AND last_seen_at < ?
                       AND NOT EXISTS (SELECT 1 FROM stage_finding s WHERE s.fingerprint = issue.fingerprint)
                    """);
            ps.setTimestamp(1, scannedAt);
            ps.setLong(2, cmd.projectId());
            ps.setArray(3, con.createArrayOf("text", types.toArray()));
            ps.setTimestamp(4, scannedAt);
            return ps;
        });
    }

    /** One row per fingerprint; when a report repeats an issue (several dependency paths) keep the most severe. */
    private static List<NormalizedFinding> deduplicate(List<NormalizedFinding> findings) {
        Map<String, NormalizedFinding> byFingerprint = new LinkedHashMap<>();
        for (NormalizedFinding f : findings) {
            byFingerprint.merge(IssueFingerprint.of(f), f,
                    (a, b) -> b.severity().compareTo(a.severity()) < 0 ? b : a);
        }
        return List.copyOf(byFingerprint.values());
    }

    private List<StagedFinding> stage(List<NormalizedFinding> findings) {
        Map<PackageCoordinate, Long> packageIds = packages.resolveIds(findings.stream()
                .map(NormalizedFinding::pkg).filter(Objects::nonNull).toList());
        Map<String, Long> advisoryIds = advisories.upsert(findings.stream()
                .filter(f -> f.type() == IssueType.DEPENDENCY)
                .map(f -> new AdvisoryDraft(advisoryExternalId(f), f.title(), f.severity(), f.cvssScore(),
                        f.cveIds(), f.cweIds(), f.advisoryUrl()))
                .toList());
        return findings.stream()
                .map(f -> new StagedFinding(f, IssueFingerprint.of(f),
                        f.pkg() == null ? null : packageIds.get(f.pkg()),
                        f.type() == IssueType.DEPENDENCY ? advisoryIds.get(advisoryExternalId(f)) : null))
                .toList();
    }

    private static String advisoryExternalId(NormalizedFinding f) {
        String key = IssueFingerprint.advisoryKey(f);
        return key.startsWith("title:") ? key + "|" + f.pkg().displayName() : key;
    }

    private void loadStagingTable(List<StagedFinding> staged) {
        jdbc.execute("DROP TABLE IF EXISTS stage_finding");
        jdbc.execute("""
                CREATE TEMP TABLE stage_finding (
                    fingerprint CHAR(64) PRIMARY KEY, issue_type TEXT, module TEXT, severity TEXT, title TEXT,
                    advisory_id BIGINT, package_id BIGINT, rule_id TEXT, file_path TEXT, line_number INTEGER,
                    installed_version TEXT, recommended_version TEXT, fixed_versions TEXT[], is_direct BOOLEAN,
                    introduced_through TEXT, upgrade_path TEXT
                ) ON COMMIT DROP
                """);
        jdbc.batchUpdate("""
                INSERT INTO stage_finding VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, staged, BATCH, (ps, s) -> {
            NormalizedFinding f = s.finding();
            ps.setString(1, s.fingerprint());
            ps.setString(2, f.type().name());
            ps.setString(3, f.module());
            ps.setString(4, f.severity().name());
            ps.setString(5, f.title());
            setLong(ps, 6, s.advisoryId());
            setLong(ps, 7, s.packageId());
            ps.setString(8, f.ruleId());
            ps.setString(9, f.filePath());
            if (f.lineNumber() == null) {
                ps.setNull(10, Types.INTEGER);
            } else {
                ps.setInt(10, f.lineNumber());
            }
            ps.setString(11, f.installedVersion());
            ps.setString(12, f.recommendedVersion());
            ps.setArray(13, ps.getConnection().createArrayOf("text", f.fixedVersions().toArray()));
            if (f.direct() == null) {
                ps.setNull(14, Types.BOOLEAN);
            } else {
                ps.setBoolean(14, f.direct());
            }
            ps.setString(15, f.introducedThrough());
            ps.setString(16, f.upgradePath());
        });
    }

    private static void setLong(java.sql.PreparedStatement ps, int index, Long value) throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }

    private int count(String sql, Object... params) {
        return client.sql(sql).params(params).query(Integer.class).single();
    }

    private record StagedFinding(NormalizedFinding finding, String fingerprint, Long packageId, Long advisoryId) {
    }
}
