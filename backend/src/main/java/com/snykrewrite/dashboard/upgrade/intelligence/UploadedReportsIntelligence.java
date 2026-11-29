package com.snykrewrite.dashboard.upgrade.intelligence;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Offline fallback: what any uploaded report has said about this exact version, across all projects.
 * Useful for current versions; usually silent for target versions (nobody has scanned them yet).
 */
@Component
@Order(3)
class UploadedReportsIntelligence implements VulnerabilityIntelligence {

    private final JdbcClient jdbc;
    private final Clock clock;

    UploadedReportsIntelligence(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public IntelligenceSource source() {
        return IntelligenceSource.UPLOADED_REPORTS;
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public Optional<VersionRisk> assess(PackageCoordinate pkg, String version) {
        record Row(String id, String severity) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT DISTINCT coalesce(a.cve_ids[1], a.external_id) AS id, a.severity
                        FROM issue_observation o
                        JOIN issue i ON i.id = o.issue_id
                        JOIN software_package p ON p.id = i.package_id
                        JOIN advisory a ON a.id = i.advisory_id
                        WHERE p.ecosystem = ? AND p.namespace = ? AND p.name = ? AND o.installed_version = ?
                        """)
                .params(pkg.ecosystem(), pkg.namespace(), pkg.name(), version)
                .query((rs, n) -> new Row(rs.getString(1), rs.getString(2)))
                .list();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        List<String> ids = new ArrayList<>();
        List<Severity> severities = new ArrayList<>();
        rows.stream().collect(java.util.stream.Collectors.toMap(Row::id, Row::severity, (a, b) -> a))
                .forEach((id, sev) -> {
                    ids.add(id);
                    severities.add(Severity.valueOf(sev));
                });
        return Optional.of(new VersionRisk(pkg, version, source(), SeverityCounts.of(severities), ids, clock.instant()));
    }
}
