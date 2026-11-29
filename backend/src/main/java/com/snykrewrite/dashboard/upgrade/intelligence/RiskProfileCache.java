package com.snykrewrite.dashboard.upgrade.intelligence;

import com.snykrewrite.dashboard.catalog.PackageCatalog;
import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/** Durable TTL cache ({@code version_risk_profile}) so remote APIs are hit once per package version per week. */
@Repository
class RiskProfileCache {

    private final JdbcClient jdbc;
    private final PackageCatalog packages;
    private final DashboardProperties properties;
    private final Clock clock;

    RiskProfileCache(JdbcClient jdbc, PackageCatalog packages, DashboardProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.packages = packages;
        this.properties = properties;
        this.clock = clock;
    }

    Optional<VersionRisk> find(PackageCoordinate pkg, String version, IntelligenceSource source) {
        return jdbc.sql("""
                        SELECT r.* FROM version_risk_profile r
                        JOIN software_package p ON p.id = r.package_id
                        WHERE p.ecosystem = ? AND p.namespace = ? AND p.name = ? AND r.version = ? AND r.source = ?
                          AND r.expires_at > ?
                        """)
                .params(pkg.ecosystem(), pkg.namespace(), pkg.name(), version, source.name(),
                        Timestamp.from(clock.instant()))
                .query((rs, n) -> new VersionRisk(pkg, version, source,
                        new SeverityCounts(rs.getInt("critical_count"), rs.getInt("high_count"),
                                rs.getInt("medium_count"), rs.getInt("low_count")),
                        Arrays.asList((String[]) rs.getArray("advisory_ids").getArray()),
                        rs.getTimestamp("fetched_at").toInstant()))
                .optional();
    }

    void store(VersionRisk risk) {
        long packageId = packages.resolveId(risk.pkg());
        Instant now = clock.instant();
        jdbc.sql("""
                        INSERT INTO version_risk_profile (package_id, version, source, critical_count, high_count,
                               medium_count, low_count, advisory_ids, fetched_at, expires_at)
                        VALUES (:pkg, :version, :source, :c, :h, :m, :l, string_to_array(:ids, ','), :now, :expires)
                        ON CONFLICT ON CONSTRAINT uq_version_risk_profile DO UPDATE
                           SET critical_count = EXCLUDED.critical_count, high_count = EXCLUDED.high_count,
                               medium_count = EXCLUDED.medium_count, low_count = EXCLUDED.low_count,
                               advisory_ids = EXCLUDED.advisory_ids, fetched_at = EXCLUDED.fetched_at,
                               expires_at = EXCLUDED.expires_at
                        """)
                .param("pkg", packageId)
                .param("version", risk.version())
                .param("source", risk.source().name())
                .param("c", risk.counts().critical())
                .param("h", risk.counts().high())
                .param("m", risk.counts().medium())
                .param("l", risk.counts().low())
                .param("ids", String.join(",", risk.advisoryIds()))
                .param("now", Timestamp.from(now))
                .param("expires", Timestamp.from(now.plus(properties.intelligence().cacheTtl())))
                .update();
    }
}
