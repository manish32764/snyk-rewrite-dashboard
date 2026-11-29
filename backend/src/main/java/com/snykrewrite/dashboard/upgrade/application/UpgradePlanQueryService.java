package com.snykrewrite.dashboard.upgrade.application;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The project's current upgrade plan (from its latest dependency snapshot), each row joined with the latest
 * compatibility verdict for exactly that upgrade - the Renovate-style "Package / Change / Confidence" table.
 */
@Service
@Transactional(readOnly = true)
public class UpgradePlanQueryService {

    private final JdbcClient jdbc;

    public UpgradePlanQueryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record PlanRow(long id, String module, String ecosystem, String packageName, String currentVersion,
                          String targetVersion, Boolean direct, String introducedThrough, SeverityCounts fixes,
                          boolean majorVersionJump, Long analysisId, String analysisStatus, String verdict,
                          Integer requiredJavaRelease, Integer projectJavaRelease) {
    }

    public List<PlanRow> plan(long projectId) {
        return jdbc.sql("""
                        WITH latest AS (
                            SELECT id FROM scan_snapshot WHERE project_id = :project AND covers_dependencies
                            ORDER BY scanned_at DESC, id DESC LIMIT 1)
                        SELECT u.*, p.ecosystem, p.namespace, p.name,
                               a.id AS analysis_id, a.status AS analysis_status, a.verdict,
                               a.required_java_release, a.project_java_release
                        FROM upgrade_recommendation u
                        JOIN latest l ON l.id = u.snapshot_id
                        JOIN software_package p ON p.id = u.package_id
                        LEFT JOIN LATERAL (
                            SELECT * FROM compatibility_analysis ca
                            WHERE ca.project_id = u.project_id AND ca.package_id = u.package_id
                              AND ca.from_version = u.current_version AND ca.to_version = u.target_version
                            ORDER BY ca.requested_at DESC LIMIT 1) a ON TRUE
                        ORDER BY u.critical_count DESC, u.high_count DESC, u.issue_count DESC, p.name
                        """)
                .param("project", projectId)
                .query((rs, n) -> new PlanRow(rs.getLong("id"), rs.getString("module"), rs.getString("ecosystem"),
                        rs.getString("namespace").isEmpty() ? rs.getString("name")
                                : rs.getString("namespace") + ":" + rs.getString("name"),
                        rs.getString("current_version"), rs.getString("target_version"),
                        (Boolean) rs.getObject("is_direct"), rs.getString("introduced_through"),
                        new SeverityCounts(rs.getInt("critical_count"), rs.getInt("high_count"),
                                rs.getInt("medium_count"), rs.getInt("low_count")),
                        rs.getBoolean("major_version_jump"),
                        rs.getObject("analysis_id") == null ? null : rs.getLong("analysis_id"),
                        rs.getString("analysis_status"), rs.getString("verdict"),
                        rs.getObject("required_java_release") == null ? null : rs.getInt("required_java_release"),
                        rs.getObject("project_java_release") == null ? null : rs.getInt("project_java_release")))
                .list();
    }
}
