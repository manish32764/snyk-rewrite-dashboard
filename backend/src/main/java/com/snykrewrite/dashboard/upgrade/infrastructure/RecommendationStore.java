package com.snykrewrite.dashboard.upgrade.infrastructure;

import com.snykrewrite.dashboard.catalog.PackageCatalog;
import com.snykrewrite.dashboard.upgrade.domain.RecommendationDraft;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Types;
import java.util.List;
import java.util.Map;

/** Persists the upgrade plan attached to a snapshot. */
@Repository
public class RecommendationStore {

    private final JdbcTemplate jdbc;
    private final PackageCatalog packages;

    public RecommendationStore(JdbcTemplate jdbc, PackageCatalog packages) {
        this.jdbc = jdbc;
        this.packages = packages;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void save(long projectId, long snapshotId, List<RecommendationDraft> drafts) {
        if (drafts.isEmpty()) {
            return;
        }
        Map<com.snykrewrite.dashboard.shared.domain.PackageCoordinate, Long> ids =
                packages.resolveIds(drafts.stream().map(RecommendationDraft::pkg).toList());
        jdbc.batchUpdate("""
                INSERT INTO upgrade_recommendation (snapshot_id, project_id, module, package_id, current_version,
                    target_version, is_direct, introduced_through, issue_count, critical_count, high_count,
                    medium_count, low_count, major_version_jump)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_upgrade_recommendation DO NOTHING
                """, drafts, 500, (ps, d) -> {
            ps.setLong(1, snapshotId);
            ps.setLong(2, projectId);
            ps.setString(3, d.module());
            ps.setLong(4, ids.get(d.pkg()));
            ps.setString(5, d.currentVersion());
            ps.setString(6, d.targetVersion());
            if (d.direct() == null) {
                ps.setNull(7, Types.BOOLEAN);
            } else {
                ps.setBoolean(7, d.direct());
            }
            ps.setString(8, d.introducedThrough());
            ps.setInt(9, d.severities().total());
            ps.setInt(10, d.severities().critical());
            ps.setInt(11, d.severities().high());
            ps.setInt(12, d.severities().medium());
            ps.setInt(13, d.severities().low());
            ps.setBoolean(14, d.majorVersionJump());
        });
    }
}
