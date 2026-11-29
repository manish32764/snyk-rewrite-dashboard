package com.snykrewrite.dashboard.findings.application;

import com.snykrewrite.dashboard.findings.domain.IssueStatus;
import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Read side for issues and scan history of one project. */
@Service
@Transactional(readOnly = true)
public class IssueQueryService {

    private final JdbcClient jdbc;

    public IssueQueryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record IssueCriteria(IssueStatus status, IssueType type, Severity severity, String search) {
    }

    public record IssueView(long id, String type, String status, String severity, String title, String module,
                            String packageName, String installedVersion, String recommendedVersion,
                            List<String> fixedVersions, Boolean direct, String introducedThrough,
                            String advisoryId, String advisoryUrl, List<String> cves, Double cvss,
                            String ruleId, String filePath, Integer line, Instant firstSeenAt,
                            Instant lastSeenAt, Instant resolvedAt) {
    }

    public record SnapshotView(long id, long uploadId, String fileName, Instant scannedAt, SeverityCounts observed,
                               int newIssues, int reopened, int resolved, boolean dependencies, boolean code) {
    }

    public PageResponse<IssueView> issues(long projectId, IssueCriteria c, int page, int size) {
        List<String> where = new ArrayList<>(List.of("i.project_id = :project"));
        Map<String, Object> params = new HashMap<>(Map.of("project", projectId));
        if (c.status() != null) {
            where.add("i.status = :status");
            params.put("status", c.status().name());
        }
        if (c.type() != null) {
            where.add("i.issue_type = :type");
            params.put("type", c.type().name());
        }
        if (c.severity() != null) {
            where.add("i.severity = :severity");
            params.put("severity", c.severity().name());
        }
        if (c.search() != null && !c.search().isBlank()) {
            where.add("(i.title ILIKE :q OR p.name ILIKE :q OR p.namespace ILIKE :q OR i.file_path ILIKE :q "
                    + "OR a.external_id ILIKE :q OR :rawq = ANY (a.cve_ids))");
            params.put("q", "%" + c.search().trim() + "%");
            params.put("rawq", c.search().trim().toUpperCase());
        }
        String predicate = String.join(" AND ", where);
        String from = """
                FROM issue i
                LEFT JOIN software_package p ON p.id = i.package_id
                LEFT JOIN advisory a ON a.id = i.advisory_id
                LEFT JOIN issue_observation o ON o.issue_id = i.id AND o.snapshot_id = i.last_seen_snapshot_id
                """ + " WHERE " + predicate; // outside the text block: trailing spaces there are stripped
        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<IssueView> items = jdbc.sql("""
                        SELECT i.*, p.namespace, p.name AS package_name, a.external_id, a.reference_url, a.cve_ids,
                               a.cvss_score, o.installed_version, o.recommended_version, o.fixed_versions,
                               o.is_direct, o.introduced_through
                        """ + from + """

                        ORDER BY CASE i.severity WHEN 'CRITICAL' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,
                                 i.title, i.id
                        LIMIT :limit OFFSET :offset
                        """)
                .params(params)
                .query((rs, n) -> new IssueView(rs.getLong("id"), rs.getString("issue_type"), rs.getString("status"),
                        rs.getString("severity"), rs.getString("title"), rs.getString("module"),
                        rs.getString("package_name") == null ? null
                                : (rs.getString("namespace").isEmpty() ? "" : rs.getString("namespace") + ":")
                                + rs.getString("package_name"),
                        rs.getString("installed_version"), rs.getString("recommended_version"),
                        strings(rs.getArray("fixed_versions")),
                        (Boolean) rs.getObject("is_direct"), rs.getString("introduced_through"),
                        rs.getString("external_id"), rs.getString("reference_url"), strings(rs.getArray("cve_ids")),
                        rs.getObject("cvss_score") == null ? null : rs.getDouble("cvss_score"),
                        rs.getString("rule_id"), rs.getString("file_path"),
                        rs.getObject("line_number") == null ? null : rs.getInt("line_number"),
                        instant(rs.getTimestamp("first_seen_at")), instant(rs.getTimestamp("last_seen_at")),
                        instant(rs.getTimestamp("resolved_at"))))
                .list();
        long total = jdbc.sql("SELECT count(*) " + from).params(params).query(Long.class).single();
        return new PageResponse<>(items, total, page, size);
    }

    public List<SnapshotView> snapshots(long projectId) {
        return jdbc.sql("""
                        SELECT s.*, u.original_filename FROM scan_snapshot s
                        JOIN report_upload u ON u.id = s.report_upload_id
                        WHERE s.project_id = ? ORDER BY s.scanned_at DESC, s.id DESC
                        """)
                .param(projectId)
                .query((rs, n) -> new SnapshotView(rs.getLong("id"), rs.getLong("report_upload_id"),
                        rs.getString("original_filename"), instant(rs.getTimestamp("scanned_at")),
                        new SeverityCounts(rs.getInt("critical_count"), rs.getInt("high_count"),
                                rs.getInt("medium_count"), rs.getInt("low_count")),
                        rs.getInt("new_count"), rs.getInt("reopened_count"), rs.getInt("resolved_count"),
                        rs.getBoolean("covers_dependencies"), rs.getBoolean("covers_code")))
                .list();
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
