package com.snykrewrite.dashboard.transfer;

import com.snykrewrite.dashboard.config.DashboardProperties;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Moves the whole analysis (every table of the {@code dashboard} schema) between machines as one zip of CSV files, so
 * another machine gets the same projects, findings, plans, compatibility results and inventory without cloning or
 * scanning again. CSV (PostgreSQL COPY) keeps it independent of the PostgreSQL version; ids are kept as they are.
 */
@Service
public class DataTransferService {

    private static final Logger log = LoggerFactory.getLogger(DataTransferService.class);
    static final int FORMAT = 1;
    private static final String SCHEMA = "dashboard";
    private static final Set<String> SKIPPED = Set.of("flyway_schema_history");

    private final DataSource dataSource;
    private final JsonMapper json;
    private final DashboardProperties properties;
    private final String seedFile;

    DataTransferService(DataSource dataSource, JsonMapper json, DashboardProperties properties,
                        @Value("${dashboard.data.seed-file:}") String seedFile) {
        this.dataSource = dataSource;
        this.json = json;
        this.properties = properties;
        this.seedFile = seedFile;
    }

    public record TableCount(String table, long rows) {
    }

    public record Summary(String schemaVersion, Instant exportedAt, long projects, List<TableCount> tables) {
    }

    // ------------------------------------------------------------------------------------------------ export

    /** Writes the zip: {@code manifest.json} plus {@code tables/<table>.csv} for every table. */
    public Summary export(OutputStream target) throws IOException, SQLException {
        try (Connection c = dataSource.getConnection(); ZipOutputStream zip = new ZipOutputStream(target)) {
            c.setAutoCommit(false);
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); // one consistent snapshot
            CopyManager copy = c.unwrap(PGConnection.class).getCopyAPI();
            List<TableCount> counts = new ArrayList<>();
            ObjectNode manifest = json.createObjectNode();
            ArrayNode tables = manifest.putArray("tables");
            for (String table : tables(c)) {
                List<String> columns = columns(c, table);
                zip.putNextEntry(new ZipEntry("tables/" + table + ".csv"));
                long rows = copy.copyOut("COPY (SELECT " + String.join(", ", quote(columns)) + " FROM " + SCHEMA + "." + quote(table)
                        + ") TO STDOUT WITH (FORMAT csv, HEADER true)", new NoClose(zip));
                zip.closeEntry();
                counts.add(new TableCount(table, rows));
                ObjectNode t = tables.addObject();
                t.put("name", table);
                t.put("rows", rows);
            }
            String version = schemaVersion(c);
            Instant now = Instant.now();
            manifest.put("format", FORMAT);
            manifest.put("schemaVersion", version);
            manifest.put("exportedAt", now.toString());
            manifest.put("application", "snyk-rewrite-dashboard");
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(json.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(("""
                    Snyk Rewrite Dashboard data export (%s, schema version %s).
                    Load it on another machine: open the app, Import > Move data between machines > Load a data zip,
                    or start the Docker setup with this file as data/seed.zip (loaded automatically into an empty database).
                    """.formatted(now, version)).getBytes());
            zip.closeEntry();
            c.rollback();
            long projects = counts.stream().filter(t -> t.table().equals("project")).mapToLong(TableCount::rows).sum();
            return new Summary(version, now, projects, counts);
        }
    }

    // ------------------------------------------------------------------------------------------------ import

    /**
     * Replaces every table with the zip's contents, in one transaction (all or nothing). The zip must come from the same
     * or an older schema version; columns are matched by name, so newer columns simply keep their defaults.
     */
    public Summary load(Path zipFile) throws IOException, SQLException {
        try (ZipFile zip = new ZipFile(zipFile.toFile()); Connection c = dataSource.getConnection()) {
            ZipEntry manifestEntry = zip.getEntry("manifest.json");
            if (manifestEntry == null) {
                throw new IllegalArgumentException("Not a dashboard data export: manifest.json is missing.");
            }
            JsonNode manifest;
            try (InputStream in = zip.getInputStream(manifestEntry)) {
                manifest = json.readTree(in);
            }
            String theirs = manifest.path("schemaVersion").asString("");
            String ours = schemaVersion(c);
            if (compareVersions(theirs, ours) > 0) {
                throw new IllegalArgumentException("This export comes from a newer version of the app (schema " + theirs
                        + ", this one has " + ours + "). Update the app first.");
            }
            List<String> present = new ArrayList<>();
            manifest.path("tables").forEach(t -> present.add(t.path("name").asString()));
            List<String> ours2 = tables(c);
            List<String> load = order(c, ours2.stream().filter(present::contains).toList());

            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("TRUNCATE " + String.join(", ", ours2.stream().map(t -> SCHEMA + "." + quote(t)).toList()) + " RESTART IDENTITY CASCADE");
                CopyManager copy = c.unwrap(PGConnection.class).getCopyAPI();
                List<TableCount> counts = new ArrayList<>();
                for (String table : load) {
                    ZipEntry e = zip.getEntry("tables/" + table + ".csv");
                    if (e == null) {
                        continue;
                    }
                    List<String> header;
                    try (InputStream in = zip.getInputStream(e)) {
                        header = header(in);
                    }
                    if (header.isEmpty()) {
                        continue;
                    }
                    Set<String> known = new HashSet<>(columns(c, table));
                    List<String> missing = header.stream().filter(h -> !known.contains(h)).toList();
                    if (!missing.isEmpty()) {
                        throw new IllegalArgumentException("Table " + table + " has columns this version does not know: " + missing);
                    }
                    try (InputStream in = zip.getInputStream(e)) {
                        long rows = copy.copyIn("COPY " + SCHEMA + "." + quote(table) + " (" + String.join(", ", quote(header))
                                + ") FROM STDIN WITH (FORMAT csv, HEADER true)", in);
                        counts.add(new TableCount(table, rows));
                    }
                }
                resetIdentities(c);
                c.commit();
                clearMissingLocalPaths();
                long projects = counts.stream().filter(t -> t.table().equals("project")).mapToLong(TableCount::rows).sum();
                log.info("Loaded data export {} (schema {}): {} projects, {} tables", zipFile.getFileName(), theirs, projects, counts.size());
                return new Summary(theirs, Instant.parse(manifest.path("exportedAt").asString(Instant.now().toString())), projects, counts);
            } catch (SQLException | RuntimeException | IOException ex) {
                c.rollback();
                throw ex;
            }
        }
    }

    /** Docker / first start: loads {@code dashboard.data.seed-file} when the database has no projects yet. */
    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    void seed() {
        if (seedFile == null || seedFile.isBlank()) {
            return;
        }
        Path file = Path.of(seedFile);
        if (!Files.isRegularFile(file)) {
            log.info("No seed data at {}", file);
            return;
        }
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT count(*) FROM " + SCHEMA + ".project")) {
            rs.next();
            if (rs.getLong(1) > 0) {
                log.info("Seed data skipped: the database already has {} projects", rs.getLong(1));
                return;
            }
        } catch (SQLException e) {
            log.warn("Seed data check failed", e);
            return;
        }
        try {
            Summary s = load(file);
            log.info("Seed data loaded from {}: {} projects", file, s.projects());
        } catch (Exception e) {
            log.error("Seed data from {} could not be loaded", file, e);
        }
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** A repository folder recorded on another machine does not exist here: fall back to {@code <repos-root>/<owner>__<name>}. */
    private void clearMissingLocalPaths() throws SQLException {
        try (Connection c = dataSource.getConnection();
             PreparedStatement select = c.prepareStatement("SELECT id, local_path FROM " + SCHEMA + ".project WHERE local_path IS NOT NULL");
             PreparedStatement clear = c.prepareStatement("UPDATE " + SCHEMA + ".project SET local_path = NULL WHERE id = ?")) {
            try (ResultSet rs = select.executeQuery()) {
                while (rs.next()) {
                    boolean exists;
                    try {
                        exists = Files.isDirectory(Path.of(rs.getString(2)));
                    } catch (RuntimeException invalid) {
                        exists = false;
                    }
                    if (!exists) {
                        clear.setLong(1, rs.getLong(1));
                        clear.addBatch();
                    }
                }
            }
            clear.executeBatch();
        }
    }

    private static List<String> tables(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = ? AND table_type = 'BASE TABLE' ORDER BY table_name""")) {
            ps.setString(1, SCHEMA);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (!SKIPPED.contains(rs.getString(1))) {
                        out.add(rs.getString(1));
                    }
                }
            }
        }
        return out;
    }

    /** Stored columns only (generated columns are computed again on load). */
    private static List<String> columns(Connection c, String table) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT column_name FROM information_schema.columns
                 WHERE table_schema = ? AND table_name = ? AND is_generated = 'NEVER' ORDER BY ordinal_position""")) {
            ps.setString(1, SCHEMA);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    /** Parents before children, following the foreign keys. */
    private static List<String> order(Connection c, List<String> tables) throws SQLException {
        Map<String, Set<String>> parents = new HashMap<>();
        tables.forEach(t -> parents.put(t, new LinkedHashSet<>()));
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT child.relname, parent.relname
                  FROM pg_constraint k
                  JOIN pg_class child ON child.oid = k.conrelid
                  JOIN pg_class parent ON parent.oid = k.confrelid
                  JOIN pg_namespace n ON n.oid = child.relnamespace
                 WHERE k.contype = 'f' AND n.nspname = ?""")) {
            ps.setString(1, SCHEMA);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (parents.containsKey(rs.getString(1)) && parents.containsKey(rs.getString(2)) && !rs.getString(1).equals(rs.getString(2))) {
                        parents.get(rs.getString(1)).add(rs.getString(2));
                    }
                }
            }
        }
        List<String> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        while (out.size() < tables.size()) {
            boolean progressed = false;
            for (String t : tables) {
                if (!done.contains(t) && done.containsAll(parents.get(t))) {
                    out.add(t);
                    done.add(t);
                    progressed = true;
                }
            }
            if (!progressed) { // a cycle: load the rest as they come
                tables.stream().filter(t -> !done.contains(t)).forEach(out::add);
                break;
            }
        }
        return out;
    }

    /** New rows continue after the loaded ids. */
    private static void resetIdentities(Connection c) throws SQLException {
        Map<String, String> identity = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("""
                SELECT table_name, column_name FROM information_schema.columns
                 WHERE table_schema = ? AND (is_identity = 'YES' OR column_default LIKE 'nextval(%')""")) {
            ps.setString(1, SCHEMA);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    identity.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        try (Statement st = c.createStatement()) {
            for (var e : identity.entrySet()) {
                String table = SCHEMA + "." + quote(e.getKey());
                String col = quote(e.getValue());
                st.execute("SELECT setval(pg_get_serial_sequence('" + table + "', '" + e.getValue() + "'), "
                        + "COALESCE((SELECT max(" + col + ") FROM " + table + "), 0) + 1, false)");
            }
        }
    }

    private static String schemaVersion(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT version FROM " + SCHEMA + ".flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1")) {
            return rs.next() ? rs.getString(1) : "0";
        }
    }

    static int compareVersions(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isBlank() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isBlank() ? Integer.parseInt(y[i]) : 0;
            if (p != q) {
                return Integer.compare(p, q);
            }
        }
        return 0;
    }

    /** The CSV header line, split on commas (column names never contain commas or quotes). */
    private static List<String> header(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = in.read()) != -1 && ch != '\n') {
            if (ch != '\r') {
                sb.append((char) ch);
            }
        }
        if (sb.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String h : sb.toString().split(",")) {
            out.add(h.replace("\"", "").trim());
        }
        return out;
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    private static List<String> quote(List<String> identifiers) {
        return identifiers.stream().map(DataTransferService::quote).toList();
    }

    /** COPY closes the stream it writes to; the zip must stay open for the next entry. */
    private static final class NoClose extends FilterOutputStream {
        NoClose(OutputStream out) {
            super(out);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }
}
