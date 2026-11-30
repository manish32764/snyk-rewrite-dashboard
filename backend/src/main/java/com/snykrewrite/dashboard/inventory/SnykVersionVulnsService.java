package com.snykrewrite.dashboard.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vulnerabilities of jar versions as Snyk's public vulnerability database (security.snyk.io) lists them - the same
 * data as the Snyk portal, without a Snyk account. Fetched only when someone asks ("Fetch from Snyk"), politely
 * (one version at a time, a pause between them), and stored so comparisons never fetch again.
 */
@Service
public class SnykVersionVulnsService {

    private static final Logger log = LoggerFactory.getLogger(SnykVersionVulnsService.class);
    private static final String BASE = "https://security.snyk.io/package/maven/";
    /** One table row: its severity marker, then the link to the advisory and its title. */
    private static final Pattern ROW = Pattern.compile(
            "severity__item--(critical|high|medium|low)[^\"]*\"[\\s\\S]{0,900}?href=\"/vuln/(SNYK-[A-Za-z0-9-]+)\"[^>]*>(?:<!--[^>]*-->)*([^<]+)");
    private static final int MAX_VERSIONS = 60;

    public record Vuln(String id, String severity, String title) {
    }

    public record VersionVulns(String version, String status, int critical, int high, int medium, int low, int total,
                               List<Vuln> vulns, Instant fetchedAt, String url, String error) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    SnykVersionVulnsService(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public static String url(String coordinate, String version) {
        return BASE + URLEncoder.encode(coordinate, StandardCharsets.UTF_8) + "/" + URLEncoder.encode(version, StandardCharsets.UTF_8);
    }

    /** What is stored for these versions (no fetching). */
    public List<VersionVulns> stored(String coordinate, List<String> versions) {
        Map<String, VersionVulns> found = new LinkedHashMap<>();
        jdbc.sql("SELECT version, status, vulns::text, error, fetched_at FROM snyk_version_vulns WHERE coordinate = ? AND version = ANY(?)")
                .params(coordinate, versions.toArray(String[]::new))
                .query((rs, n) -> {
                    List<Vuln> v = List.of(json.readValue(rs.getString(3), Vuln[].class));
                    Timestamp t = rs.getTimestamp(5);
                    found.put(rs.getString(1), summary(coordinate, rs.getString(1), rs.getString(2), v, t.toInstant(), rs.getString(4)));
                    return null;
                }).list();
        return versions.stream().map(v -> found.getOrDefault(v,
                new VersionVulns(v, "NOT_FETCHED", 0, 0, 0, 0, 0, List.of(), null, url(coordinate, v), null))).toList();
    }

    /** Fetches these versions from Snyk's database now, stores them, and returns everything stored. */
    public List<VersionVulns> refresh(String coordinate, List<String> versions) {
        List<String> todo = versions.stream().distinct().limit(MAX_VERSIONS).toList();
        for (String v : todo) {
            fetch(coordinate, v);
            try {
                Thread.sleep(250); // be polite to the public site
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return stored(coordinate, versions);
    }

    /** Fetches the given jar versions (any jars, up to 60) that are not stored yet. Returns how many were fetched. */
    public int fetchMissing(List<JarSearchService.JarRef> jars) {
        int done = 0;
        for (JarSearchService.JarRef j : jars.stream().filter(j -> j.toVersion() != null && !j.toVersion().isBlank()).distinct().toList()) {
            if (done >= MAX_VERSIONS) {
                break;
            }
            boolean stored = !jdbc.sql("SELECT 1 FROM snyk_version_vulns WHERE coordinate = ? AND version = ? AND status <> 'FAILED'")
                    .params(j.packageName(), j.toVersion()).query(Integer.class).list().isEmpty();
            if (stored) {
                continue;
            }
            fetch(j.packageName(), j.toVersion());
            done++;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return done;
    }

    private void fetch(String coordinate, String version) {
        String status;
        List<Vuln> vulns = List.of();
        String error = null;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url(coordinate, version)))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "Mozilla/5.0 (compatible; vulnerability-dashboard)")
                    .header("Accept", "text/html").GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                status = "NOT_FOUND";
            } else if (response.statusCode() != 200) {
                status = "FAILED";
                error = "Snyk answered HTTP " + response.statusCode();
            } else {
                vulns = parse(response.body());
                status = "OK";
            }
        } catch (Exception e) {
            status = "FAILED";
            error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("Snyk lookup of {} {} failed: {}", coordinate, version, error);
        }
        jdbc.sql("""
                INSERT INTO snyk_version_vulns (coordinate, version, status, vulns, error, fetched_at) VALUES (?, ?, ?, ?::jsonb, ?, now())
                ON CONFLICT (coordinate, version) DO UPDATE SET status = excluded.status, vulns = excluded.vulns, error = excluded.error, fetched_at = now()
                """).params(coordinate, version, status, json.writeValueAsString(vulns), error).update();
    }

    /** Advisories listed on a version page: one per Snyk ID, with its severity and title. */
    static List<Vuln> parse(String html) {
        Map<String, Vuln> out = new LinkedHashMap<>();
        Matcher m = ROW.matcher(html);
        while (m.find()) {
            out.putIfAbsent(m.group(2), new Vuln(m.group(2), m.group(1).toUpperCase(), m.group(3).trim()));
        }
        return new ArrayList<>(out.values());
    }

    private static VersionVulns summary(String coordinate, String version, String status, List<Vuln> v, Instant at, String error) {
        int c = count(v, "CRITICAL");
        int h = count(v, "HIGH");
        int m = count(v, "MEDIUM");
        int l = count(v, "LOW");
        return new VersionVulns(version, status, c, h, m, l, v.size(), v, at, url(coordinate, version), error);
    }

    private static int count(List<Vuln> v, String severity) {
        return (int) v.stream().filter(x -> severity.equals(x.severity())).count();
    }
}
