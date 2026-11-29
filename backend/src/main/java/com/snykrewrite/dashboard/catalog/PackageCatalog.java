package com.snykrewrite.dashboard.catalog;

import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Shared catalogue of package identities (the {@code software_package} table). Get-or-create is set-based:
 * one batched insert with ON CONFLICT DO NOTHING, then one lookup, independent of how many packages a report has.
 */
@Repository
public class PackageCatalog {

    private final JdbcTemplate jdbc;
    private final JdbcClient client;

    public PackageCatalog(JdbcTemplate jdbc, JdbcClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    public Map<PackageCoordinate, Long> resolveIds(Collection<PackageCoordinate> coordinates) {
        List<PackageCoordinate> distinct = coordinates.stream().distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        jdbc.batchUpdate("""
                INSERT INTO software_package (ecosystem, namespace, name) VALUES (?, ?, ?)
                ON CONFLICT ON CONSTRAINT uq_software_package_identity DO NOTHING
                """, distinct, 500, (ps, c) -> {
            ps.setString(1, c.ecosystem());
            ps.setString(2, c.namespace());
            ps.setString(3, c.name());
        });
        Map<PackageCoordinate, Long> ids = new HashMap<>();
        jdbc.execute((java.sql.Connection con) -> {
            Array ecosystems = con.createArrayOf("text", distinct.stream().map(PackageCoordinate::ecosystem).toArray());
            Array namespaces = con.createArrayOf("text", distinct.stream().map(PackageCoordinate::namespace).toArray());
            Array names = con.createArrayOf("text", distinct.stream().map(PackageCoordinate::name).toArray());
            try (var ps = con.prepareStatement("""
                    SELECT p.id, p.ecosystem, p.namespace, p.name
                    FROM software_package p
                    JOIN unnest(?::text[], ?::text[], ?::text[]) AS k(ecosystem, namespace, name)
                      ON p.ecosystem = k.ecosystem AND p.namespace = k.namespace AND p.name = k.name
                    """)) {
                ps.setArray(1, ecosystems);
                ps.setArray(2, namespaces);
                ps.setArray(3, names);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        ids.put(new PackageCoordinate(rs.getString(2), rs.getString(3), rs.getString(4)), rs.getLong(1));
                    }
                }
            }
            return null;
        });
        return ids;
    }

    public long resolveId(PackageCoordinate coordinate) {
        return resolveIds(List.of(coordinate)).get(coordinate);
    }

    public Optional<Long> findId(PackageCoordinate c) {
        return client.sql("SELECT id FROM software_package WHERE ecosystem = ? AND namespace = ? AND name = ?")
                .params(c.ecosystem(), c.namespace(), c.name())
                .query(Long.class)
                .optional();
    }

    public PackageCoordinate get(long id) {
        return client.sql("SELECT ecosystem, namespace, name FROM software_package WHERE id = ?")
                .param(id)
                .query((rs, n) -> new PackageCoordinate(rs.getString(1), rs.getString(2), rs.getString(3)))
                .optional()
                .orElseThrow(() -> new ResourceNotFoundException("Package", id));
    }
}
