package com.snykrewrite.dashboard.portfolio;

import com.snykrewrite.dashboard.portfolio.PortfolioViews.FixEffort;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.PackageHotspot;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.ProjectRow;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.SeverityByType;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.Summary;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.TrendPoint;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.UpgradeLine;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.shared.web.PageResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Read side of the portfolio dashboard. Pure SQL projections over the normalised schema; no entity loading.
 * Every query honours the same {@link PortfolioFilter}.
 */
@Service
@Transactional(readOnly = true)
public class PortfolioQueryService {

    /** Latest snapshot per project that covered dependencies: the source of the current upgrade plan. */
    static final String LATEST_DEPENDENCY_SNAPSHOT = """
            SELECT DISTINCT ON (s.project_id) s.id, s.project_id
            FROM scan_snapshot s
            WHERE s.covers_dependencies
            ORDER BY s.project_id, s.scanned_at DESC, s.id DESC
            """;

    private static final Map<String, String> SORTS = Map.of(
            "risk", "risk_score DESC, r.slug",
            "critical", "r.open_critical DESC, r.open_high DESC, r.slug",
            "open", "(r.open_critical + r.open_high + r.open_medium + r.open_low) DESC, r.slug",
            "resolved", "r.resolved DESC, r.slug",
            "resolution", "resolution_rate DESC, r.slug",
            "name", "r.slug",
            "scanned", "r.last_scanned_at DESC NULLS LAST, r.slug");

    private final JdbcClient jdbc;

    public PortfolioQueryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Summary summary(PortfolioFilter filter) {
        ProjectFilterSql f = ProjectFilterSql.of(filter);
        Map<String, Object> row = jdbc.sql("""
                        SELECT count(*)                                        AS projects,
                               count(*) FILTER (WHERE r.open_critical > 0)     AS with_critical,
                               coalesce(sum(r.open_critical), 0)               AS c,
                               coalesce(sum(r.open_high), 0)                   AS h,
                               coalesce(sum(r.open_medium), 0)                 AS m,
                               coalesce(sum(r.open_low), 0)                    AS l,
                               coalesce(sum(r.open_dependency), 0)             AS dep,
                               coalesce(sum(r.open_code), 0)                   AS code,
                               coalesce(sum(r.resolved), 0)                    AS resolved,
                               max(r.last_scanned_at)                          AS last_scanned
                        FROM project_risk_summary r
                        WHERE %s
                        """.formatted(f.where()))
                .params(f.params())
                .query().singleRow();
        Map<String, Object> params = new HashMap<>(f.params());
        int packages = jdbc.sql("""
                        SELECT count(DISTINCT i.package_id) FROM issue i
                        WHERE i.status = 'OPEN' AND i.package_id IS NOT NULL AND i.project_id IN (%s)
                        """.formatted(f.projectIdSubquery()))
                .params(params).query(Integer.class).single();
        int candidates = jdbc.sql("""
                        WITH latest AS (%s)
                        SELECT count(*) FROM upgrade_recommendation u JOIN latest l ON l.id = u.snapshot_id
                        WHERE u.target_version IS NOT NULL AND u.project_id IN (%s)
                        """.formatted(LATEST_DEPENDENCY_SNAPSHOT, f.projectIdSubquery()))
                .params(params).query(Integer.class).single();

        SeverityCounts open = new SeverityCounts(i(row, "c"), i(row, "h"), i(row, "m"), i(row, "l"));
        int resolved = i(row, "resolved");
        Timestamp last = (Timestamp) row.get("last_scanned");
        return new Summary(i(row, "projects"), i(row, "with_critical"), open, i(row, "dep"), i(row, "code"),
                resolved, rate(resolved, open.total()), packages, candidates, last == null ? null : last.toInstant());
    }

    public PageResponse<ProjectRow> projects(PortfolioFilter filter, String sort, int page, int size) {
        ProjectFilterSql f = ProjectFilterSql.of(filter);
        String orderBy = SORTS.getOrDefault(sort == null ? "risk" : sort, SORTS.get("risk"));
        Map<String, Object> params = new HashMap<>(f.params());
        params.put("limit", size);
        params.put("offset", (long) page * size);
        List<ProjectRow> rows = jdbc.sql("""
                        SELECT r.*,
                               (r.open_critical * 10 + r.open_high * 5 + r.open_medium * 2 + r.open_low) AS risk_score,
                               CASE WHEN (r.resolved + r.open_critical + r.open_high + r.open_medium + r.open_low) = 0 THEN 0
                                    ELSE r.resolved::float / (r.resolved + r.open_critical + r.open_high + r.open_medium + r.open_low)
                               END AS resolution_rate
                        FROM project_risk_summary r
                        WHERE %s
                        ORDER BY %s
                        LIMIT :limit OFFSET :offset
                        """.formatted(f.where(), orderBy))
                .params(params)
                .query((rs, n) -> projectRow(rs))
                .list();
        long total = jdbc.sql("SELECT count(*) FROM project_risk_summary r WHERE " + f.where())
                .params(f.params()).query(Long.class).single();
        return new PageResponse<>(rows, total, page, size);
    }

    /**
     * Open-issue curve reconstructed from issue lifecycles: an issue counts as open on day D if it was first seen
     * on or before D and not resolved by the end of D. Points are the days on which scans happened.
     */
    public List<TrendPoint> trend(PortfolioFilter filter) {
        ProjectFilterSql f = ProjectFilterSql.of(filter);
        return jdbc.sql("""
                        WITH scope AS (%s),
                             days AS (SELECT DISTINCT (s.scanned_at AT TIME ZONE 'UTC')::date AS day
                                      FROM scan_snapshot s WHERE s.project_id IN (SELECT project_id FROM scope))
                        SELECT d.day,
                               count(*) FILTER (WHERE open_on_day AND i.severity = 'CRITICAL') AS c,
                               count(*) FILTER (WHERE open_on_day AND i.severity = 'HIGH')     AS h,
                               count(*) FILTER (WHERE open_on_day AND i.severity = 'MEDIUM')   AS m,
                               count(*) FILTER (WHERE open_on_day AND i.severity = 'LOW')      AS l,
                               count(*) FILTER (WHERE (i.resolved_at AT TIME ZONE 'UTC')::date = d.day)   AS resolved,
                               count(*) FILTER (WHERE (i.first_seen_at AT TIME ZONE 'UTC')::date = d.day) AS created
                        FROM days d
                        LEFT JOIN LATERAL (
                            SELECT i.*,
                                   (i.first_seen_at AT TIME ZONE 'UTC')::date <= d.day
                                   AND (i.resolved_at IS NULL OR (i.resolved_at AT TIME ZONE 'UTC')::date > d.day)
                                   AND i.status <> 'IGNORED' AS open_on_day
                            FROM issue i WHERE i.project_id IN (SELECT project_id FROM scope)
                        ) i ON TRUE
                        GROUP BY d.day
                        ORDER BY d.day
                        """.formatted(f.projectIdSubquery()))
                .params(f.params())
                .query((rs, n) -> new TrendPoint(rs.getObject("day", java.time.LocalDate.class),
                        new SeverityCounts(rs.getInt("c"), rs.getInt("h"), rs.getInt("m"), rs.getInt("l")),
                        rs.getInt("resolved"), rs.getInt("created")))
                .list();
    }

    /** Packages causing the most open risk, with how far each repository has to move to fix them. */
    public List<PackageHotspot> hotspots(PortfolioFilter filter, int limit) {
        ProjectFilterSql f = ProjectFilterSql.of(filter);
        Map<String, Object> params = new HashMap<>(f.params());
        params.put("limit", limit);
        Map<Long, List<UpgradeLine>> lines = upgradeLines(f);
        return jdbc.sql("""
                        WITH scope AS (%s),
                             latest AS (%s),
                             rec AS (
                                SELECT u.package_id, u.project_id, u.current_version, u.target_version, u.major_version_jump
                                FROM upgrade_recommendation u JOIN latest l ON l.id = u.snapshot_id
                                WHERE u.project_id IN (SELECT project_id FROM scope)),
                             versions AS (
                                SELECT package_id, array_agg(DISTINCT current_version ORDER BY current_version) AS versions
                                FROM rec GROUP BY package_id),
                             per_project AS (
                                SELECT package_id, project_id,
                                       bool_or(target_version IS NULL) AS no_fix,
                                       bool_or(major_version_jump)     AS major_jump
                                FROM rec GROUP BY package_id, project_id),
                             effort AS (
                                SELECT package_id,
                                       count(*) FILTER (WHERE NOT no_fix AND NOT major_jump) AS same_major,
                                       count(*) FILTER (WHERE NOT no_fix AND major_jump)     AS major,
                                       count(*) FILTER (WHERE no_fix)                        AS no_fix
                                FROM per_project GROUP BY package_id)
                        SELECT p.id, p.ecosystem, p.namespace, p.name,
                               count(*) FILTER (WHERE i.severity = 'CRITICAL') AS c,
                               count(*) FILTER (WHERE i.severity = 'HIGH')     AS h,
                               count(*) FILTER (WHERE i.severity = 'MEDIUM')   AS m,
                               count(*) FILTER (WHERE i.severity = 'LOW')      AS l,
                               count(DISTINCT i.project_id)                    AS projects,
                               count(DISTINCT i.advisory_id)                   AS advisories,
                               versions.versions,
                               coalesce(effort.same_major, 0)                  AS same_major,
                               coalesce(effort.major, 0)                       AS major,
                               coalesce(effort.no_fix, 0)                      AS no_fix
                        FROM issue i
                        JOIN software_package p ON p.id = i.package_id
                        LEFT JOIN versions ON versions.package_id = p.id
                        LEFT JOIN effort ON effort.package_id = p.id
                        WHERE i.status = 'OPEN' AND i.project_id IN (SELECT project_id FROM scope)
                        GROUP BY p.id, versions.versions, effort.same_major, effort.major, effort.no_fix
                        ORDER BY count(*) FILTER (WHERE i.severity = 'CRITICAL') * 10
                               + count(*) FILTER (WHERE i.severity = 'HIGH') * 5
                               + count(*) FILTER (WHERE i.severity = 'MEDIUM') * 2
                               + count(*) FILTER (WHERE i.severity = 'LOW') DESC, p.namespace, p.name
                        LIMIT :limit
                        """.formatted(f.projectIdSubquery(), LATEST_DEPENDENCY_SNAPSHOT))
                .params(params)
                .query((rs, n) -> new PackageHotspot(rs.getLong("id"), rs.getString("ecosystem"),
                        rs.getString("namespace").isEmpty() ? rs.getString("name")
                                : rs.getString("namespace") + ":" + rs.getString("name"),
                        new SeverityCounts(rs.getInt("c"), rs.getInt("h"), rs.getInt("m"), rs.getInt("l")),
                        rs.getInt("projects"), rs.getInt("advisories"), strings(rs.getArray("versions")),
                        lines.getOrDefault(rs.getLong("id"), List.of()),
                        new FixEffort(rs.getInt("same_major"), rs.getInt("major"), rs.getInt("no_fix"))))
                .list();
    }

    /**
     * Upgrade paths per package, split by the major line in use. One target across all lines would be wrong: the
     * most common target of repositories on 9.x is a downgrade for those on 10.x.
     */
    private Map<Long, List<UpgradeLine>> upgradeLines(ProjectFilterSql f) {
        Map<Long, List<UpgradeLine>> byPackage = new HashMap<>();
        jdbc.sql("""
                        WITH scope AS (%s),
                             latest AS (%s)
                        SELECT u.package_id,
                               split_part(u.current_version, '.', 1)           AS line,
                               mode() WITHIN GROUP (ORDER BY u.target_version) AS target,
                               u.major_version_jump                            AS major_jump,
                               count(DISTINCT u.project_id)                    AS projects
                        FROM upgrade_recommendation u JOIN latest l ON l.id = u.snapshot_id
                        WHERE u.project_id IN (SELECT project_id FROM scope)
                        GROUP BY u.package_id, split_part(u.current_version, '.', 1), u.major_version_jump,
                                 (u.target_version IS NULL)
                        ORDER BY u.package_id, projects DESC, line
                        """.formatted(f.projectIdSubquery(), LATEST_DEPENDENCY_SNAPSHOT))
                .params(f.params())
                .query(rs -> {
                    byPackage.computeIfAbsent(rs.getLong("package_id"), k -> new ArrayList<>())
                            .add(new UpgradeLine(rs.getString("line"), rs.getString("target"),
                                    rs.getBoolean("major_jump"), rs.getInt("projects")));
                });
        return byPackage;
    }

    public List<SeverityByType> byType(PortfolioFilter filter) {
        ProjectFilterSql f = ProjectFilterSql.of(filter);
        return jdbc.sql("""
                        SELECT i.issue_type,
                               count(*) FILTER (WHERE i.severity = 'CRITICAL') AS c,
                               count(*) FILTER (WHERE i.severity = 'HIGH')     AS h,
                               count(*) FILTER (WHERE i.severity = 'MEDIUM')   AS m,
                               count(*) FILTER (WHERE i.severity = 'LOW')      AS l
                        FROM issue i
                        WHERE i.status = 'OPEN' AND i.project_id IN (%s)
                        GROUP BY i.issue_type ORDER BY i.issue_type
                        """.formatted(f.projectIdSubquery()))
                .params(f.params())
                .query((rs, n) -> new SeverityByType(rs.getString(1),
                        new SeverityCounts(rs.getInt("c"), rs.getInt("h"), rs.getInt("m"), rs.getInt("l"))))
                .list();
    }

    static ProjectRow projectRow(ResultSet rs) throws SQLException {
        SeverityCounts open = new SeverityCounts(rs.getInt("open_critical"), rs.getInt("open_high"),
                rs.getInt("open_medium"), rs.getInt("open_low"));
        int resolved = rs.getInt("resolved");
        Timestamp last = rs.getTimestamp("last_scanned_at");
        Integer java = rs.getObject("java_release") == null ? null : rs.getInt("java_release");
        return new ProjectRow(rs.getLong("project_id"), rs.getString("slug"), rs.getString("display_name"),
                rs.getString("build_tool"), java, open, rs.getInt("open_dependency"),
                rs.getInt("open_code"), resolved, rs.getInt("total_tracked"), rate(resolved, open.total()),
                open.weightedScore(), last == null ? null : last.toInstant());
    }

    private static double rate(int resolved, int open) {
        return resolved + open == 0 ? 0 : (double) resolved / (resolved + open);
    }

    private static int i(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).intValue();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }
}
