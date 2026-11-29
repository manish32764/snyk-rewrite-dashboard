package com.snykrewrite.dashboard.planning.tracking;

import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanRequest;
import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanView;
import com.snykrewrite.dashboard.planning.domain.WorkItem;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Persistence of tracked plans (JDBC: a plan is written once with thousands of items in one batch). */
@Repository
class TrackedPlanStore {

    private final JdbcTemplate jdbc;
    private final JdbcClient client;
    private final JsonMapper json;

    TrackedPlanStore(JdbcTemplate jdbc, JdbcClient client, JsonMapper json) {
        this.jdbc = jdbc;
        this.client = client;
        this.json = json;
    }

    record PlanRow(long id, String name, List<Long> projectIds, String strategy, int capacity, boolean includeCode,
                   boolean deferBreaking, String status, SeverityCounts baseline, int baselineRisk, Long replacedById,
                   Instant createdAt, Instant archivedAt, Instant lastReconciledAt) {

        PlanRequest request() {
            return new PlanRequest(projectIds, com.snykrewrite.dashboard.planning.domain.Strategy.valueOf(strategy),
                    capacity, 200, includeCode, deferBreaking);
        }
    }

    record ItemRow(long id, int phase, String itemKey, long projectId, String projectSlug, String kind, String title,
                   String packageName, String fromVersion, String toVersion, SeverityCounts fixes, int cost,
                   String verdict, Long analysisId, List<String> reasons, ItemStatus status, boolean resolvedByScan,
                   Instant statusChangedAt, WorkItem.Solution solution, List<String> prerequisites) {
    }

    record ProgressRow(Instant recordedAt, String trigger, int itemsDone, int itemsTotal, int pointsDone,
                       int pointsTotal, SeverityCounts open, int openRisk) {
    }

    long create(String name, PlanRequest req, PlanView plan) {
        SeverityCounts b = plan.totals().openNow();
        long id = client.sql("""
                        INSERT INTO remediation_plan (name, project_ids, strategy, capacity, include_code, defer_breaking,
                               baseline_critical, baseline_high, baseline_medium, baseline_low, baseline_risk)
                        VALUES (:name, :ids::bigint[], :strategy, :capacity, :code, :defer, :c, :h, :m, :l, :risk)
                        RETURNING id
                        """)
                .param("name", name.trim())
                .param("ids", req.projectIds().toArray(Long[]::new))
                .param("strategy", req.strategy().name())
                .param("capacity", req.capacity())
                .param("code", req.includeCode())
                .param("defer", req.deferBreaking())
                .param("c", b.critical()).param("h", b.high()).param("m", b.medium()).param("l", b.low())
                .param("risk", plan.totals().riskNow())
                .query(Long.class).single();

        record Placed(int phase, WorkItem item) {
        }
        List<Placed> items = new ArrayList<>();
        plan.phases().forEach(p -> p.items().forEach(w -> items.add(new Placed(p.number(), w))));
        jdbc.batchUpdate("""
                INSERT INTO remediation_plan_item (plan_id, phase, item_key, project_id, kind, title, package_name,
                       from_version, to_version, critical_count, high_count, medium_count, low_count, cost, verdict,
                       analysis_id, reasons, solution, prerequisites, issue_ids)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                """, items, 1_000, (ps, p) -> {
            WorkItem w = p.item();
            ps.setLong(1, id);
            ps.setInt(2, p.phase());
            ps.setString(3, w.id());
            ps.setLong(4, w.projectId());
            ps.setString(5, w.kind().name());
            ps.setString(6, w.title());
            ps.setString(7, w.packageName());
            ps.setString(8, w.fromVersion());
            ps.setString(9, w.toVersion());
            ps.setInt(10, w.fixes().critical());
            ps.setInt(11, w.fixes().high());
            ps.setInt(12, w.fixes().medium());
            ps.setInt(13, w.fixes().low());
            ps.setInt(14, w.cost());
            ps.setString(15, w.verdict());
            if (w.analysisId() == null) {
                ps.setNull(16, Types.BIGINT);
            } else {
                ps.setLong(16, w.analysisId());
            }
            ps.setArray(17, ps.getConnection().createArrayOf("text", w.reasons().toArray()));
            ps.setString(18, json.writeValueAsString(w.solution()));
            ps.setArray(19, ps.getConnection().createArrayOf("text", w.prerequisites().toArray()));
            ps.setArray(20, ps.getConnection().createArrayOf("bigint", w.solution().issueIds().toArray()));
        });
        return id;
    }

    List<PlanRow> list() {
        return client.sql("SELECT * FROM remediation_plan ORDER BY status, created_at DESC").query((rs, n) -> plan(rs)).list();
    }

    List<Long> activeIds() {
        return client.sql("SELECT id FROM remediation_plan WHERE status = 'ACTIVE'").query(Long.class).list();
    }

    PlanRow get(long id) {
        return client.sql("SELECT * FROM remediation_plan WHERE id = ?").param(id).query((rs, n) -> plan(rs))
                .optional().orElseThrow(() -> new ResourceNotFoundException("Plan", id));
    }

    List<ItemRow> items(long planId) {
        return client.sql("""
                        SELECT i.*, p.slug FROM remediation_plan_item i JOIN project p ON p.id = i.project_id
                        WHERE i.plan_id = ? ORDER BY i.phase, p.slug, i.critical_count * 10 + i.high_count * 5 DESC, i.id
                        """)
                .param(planId)
                .query((rs, n) -> new ItemRow(rs.getLong("id"), rs.getInt("phase"), rs.getString("item_key"),
                        rs.getLong("project_id"), rs.getString("slug"), rs.getString("kind"), rs.getString("title"),
                        rs.getString("package_name"), rs.getString("from_version"), rs.getString("to_version"),
                        new SeverityCounts(rs.getInt("critical_count"), rs.getInt("high_count"), rs.getInt("medium_count"), rs.getInt("low_count")),
                        rs.getInt("cost"), rs.getString("verdict"), (Long) rs.getObject("analysis_id"),
                        strings(rs.getArray("reasons")), ItemStatus.valueOf(rs.getString("status")),
                        rs.getBoolean("resolved_by_scan"), rs.getTimestamp("status_changed_at").toInstant(),
                        solution(rs.getString("solution")), strings(rs.getArray("prerequisites"))))
                .list();
    }

    void setStatus(long planId, long itemId, ItemStatus status) {
        int updated = client.sql("""
                        UPDATE remediation_plan_item SET status = ?, resolved_by_scan = FALSE, status_changed_at = now()
                        WHERE id = ? AND plan_id = ? AND EXISTS (SELECT 1 FROM remediation_plan p WHERE p.id = plan_id AND p.status = 'ACTIVE')
                        """)
                .params(status.name(), itemId, planId).update();
        if (updated == 0) {
            get(planId);
            throw new DomainRuleViolationException("Item " + itemId + " is not part of active plan " + planId);
        }
    }

    /**
     * Scan-driven status changes for one plan. A grouped upgrade is done when every issue it was planned to fix is
     * resolved (issue identity is version-independent, so this holds across multi-step upgrades); an older
     * ungrouped upgrade is done when the repository has no open issue on that package at the version being
     * upgraded from; a code fix is done when no open finding of that rule remains.
     * Scan-confirmed items whose vulnerabilities reappear go back to PLANNED.
     *
     * @return number of items whose status changed
     */
    int reconcile(long planId) {
        String stillOpen = """
                CASE
                  WHEN cardinality(i.issue_ids) > 0 THEN EXISTS (
                      SELECT 1 FROM issue x WHERE x.id = ANY (i.issue_ids) AND x.status = 'OPEN')
                  WHEN i.kind = 'UPGRADE' THEN EXISTS (
                      SELECT 1 FROM issue x
                      JOIN software_package sp ON sp.id = x.package_id
                      LEFT JOIN issue_observation o ON o.issue_id = x.id AND o.snapshot_id = x.last_seen_snapshot_id
                      WHERE x.project_id = i.project_id AND x.status = 'OPEN' AND x.issue_type = 'DEPENDENCY'
                        AND (CASE WHEN sp.namespace = '' THEN sp.name ELSE sp.namespace || ':' || sp.name END) = i.package_name
                        AND (i.from_version LIKE '% versions' OR o.installed_version IS NULL OR o.installed_version = i.from_version))
                  ELSE EXISTS (
                      SELECT 1 FROM issue x
                      WHERE x.project_id = i.project_id AND x.status = 'OPEN' AND x.issue_type = 'CODE'
                        AND coalesce(x.rule_id, x.title) = i.package_name)
                END
                """;
        int done = client.sql("""
                        UPDATE remediation_plan_item i SET status = 'DONE', resolved_by_scan = TRUE, status_changed_at = now()
                        WHERE i.plan_id = ? AND i.status IN ('PLANNED', 'IN_PROGRESS') AND NOT (%s)
                        """.formatted(stillOpen))
                .param(planId).update();
        int reopened = client.sql("""
                        UPDATE remediation_plan_item i SET status = 'PLANNED', resolved_by_scan = FALSE, status_changed_at = now()
                        WHERE i.plan_id = ? AND i.status = 'DONE' AND i.resolved_by_scan AND (%s)
                        """.formatted(stillOpen))
                .param(planId).update();
        client.sql("UPDATE remediation_plan SET last_reconciled_at = now() WHERE id = ?").param(planId).update();
        return done + reopened;
    }

    SeverityCounts openNow(List<Long> projectIds) {
        return client.sql("""
                        SELECT coalesce(sum(open_critical), 0), coalesce(sum(open_high), 0),
                               coalesce(sum(open_medium), 0), coalesce(sum(open_low), 0)
                        FROM project_risk_summary
                        WHERE cardinality(:ids::bigint[]) = 0 OR project_id = ANY (:ids::bigint[])
                        """)
                .param("ids", projectIds.toArray(Long[]::new))
                .query((rs, n) -> new SeverityCounts(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)))
                .single();
    }

    void recordProgress(long planId, String trigger, int itemsDone, int itemsTotal, int pointsDone, int pointsTotal,
                        SeverityCounts open) {
        client.sql("""
                        INSERT INTO remediation_plan_progress (plan_id, trigger, items_done, items_total, points_done,
                               points_total, open_critical, open_high, open_medium, open_low, open_risk)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(planId, trigger, itemsDone, itemsTotal, pointsDone, pointsTotal, open.critical(), open.high(),
                        open.medium(), open.low(), open.weightedScore())
                .update();
    }

    List<ProgressRow> progress(long planId) {
        return client.sql("SELECT * FROM remediation_plan_progress WHERE plan_id = ? ORDER BY recorded_at, id")
                .param(planId)
                .query((rs, n) -> new ProgressRow(rs.getTimestamp("recorded_at").toInstant(), rs.getString("trigger"),
                        rs.getInt("items_done"), rs.getInt("items_total"), rs.getInt("points_done"), rs.getInt("points_total"),
                        new SeverityCounts(rs.getInt("open_critical"), rs.getInt("open_high"), rs.getInt("open_medium"), rs.getInt("open_low")),
                        rs.getInt("open_risk")))
                .list();
    }

    void archive(long planId, Long replacedBy) {
        int updated = client.sql("""
                        UPDATE remediation_plan SET status = 'ARCHIVED', archived_at = now(), replaced_by_id = ?,
                               row_version = row_version + 1
                        WHERE id = ? AND status = 'ACTIVE'
                        """)
                .params(replacedBy, planId).update();
        if (updated == 0) {
            get(planId);
            throw new DomainRuleViolationException("Plan " + planId + " is already archived");
        }
    }

    private static PlanRow plan(ResultSet rs) throws SQLException {
        return new PlanRow(rs.getLong("id"), rs.getString("name"),
                Arrays.stream((Long[]) rs.getArray("project_ids").getArray()).toList(), rs.getString("strategy"),
                rs.getInt("capacity"), rs.getBoolean("include_code"), rs.getBoolean("defer_breaking"), rs.getString("status"),
                new SeverityCounts(rs.getInt("baseline_critical"), rs.getInt("baseline_high"), rs.getInt("baseline_medium"), rs.getInt("baseline_low")),
                rs.getInt("baseline_risk"), (Long) rs.getObject("replaced_by_id"), instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("archived_at")), instant(rs.getTimestamp("last_reconciled_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static List<String> strings(Array a) throws SQLException {
        return a == null ? List.of() : Arrays.asList((String[]) a.getArray());
    }

    private WorkItem.Solution solution(String raw) {
        if (raw == null || raw.isBlank() || raw.equals("{}")) {
            return WorkItem.Solution.NONE;
        }
        return json.readValue(raw, WorkItem.Solution.class);
    }
}
