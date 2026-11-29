package com.snykrewrite.dashboard.upgrade.intelligence;

import com.snykrewrite.dashboard.config.DashboardProperties;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;
import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Adapter for <a href="https://google.github.io/osv.dev/post-v1-query/">OSV.dev /v1/query</a>, queried by purl.
 * Pages through {@code next_page_token}; advisories are deduplicated by CVE alias so a CVE published as both a
 * GHSA and another record counts once.
 */
@Component
@Order(2)
class OsvIntelligenceClient implements VulnerabilityIntelligence {

    private static final Logger log = LoggerFactory.getLogger(OsvIntelligenceClient.class);
    private static final int MAX_PAGES = 10;

    private final HttpClient http;
    private final JsonMapper json;
    private final DashboardProperties.Intelligence.Osv config;
    private final Clock clock;

    OsvIntelligenceClient(HttpClient http, JsonMapper json, DashboardProperties properties, Clock clock) {
        this.http = http;
        this.json = json;
        this.config = properties.intelligence().osv();
        this.clock = clock;
    }

    @Override
    public IntelligenceSource source() {
        return IntelligenceSource.OSV;
    }

    @Override
    public boolean isEnabled() {
        return config.enabled();
    }

    @Override
    public Optional<VersionRisk> assess(PackageCoordinate pkg, String version) {
        Map<String, Severity> advisories = new LinkedHashMap<>();
        String pageToken = null;
        try {
            for (int page = 0; page < MAX_PAGES; page++) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("package", Map.of("purl", pkg.purl(version)));
                if (pageToken != null) {
                    body.put("page_token", pageToken);
                }
                HttpRequest request = HttpRequest.newBuilder(URI.create(config.baseUrl() + "/v1/query"))
                        .timeout(Duration.ofSeconds(20))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                        .build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    log.warn("OSV returned {} for {}", response.statusCode(), pkg.purl(version));
                    return Optional.empty();
                }
                JsonNode root = json.readTree(response.body());
                for (JsonNode v : root.path("vulns")) {
                    advisories.putIfAbsent(identity(v), severityOf(v));
                }
                pageToken = root.path("next_page_token").isMissingNode() ? null : root.path("next_page_token").asString();
                if (pageToken == null || pageToken.isBlank()) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("OSV lookup failed for {}: {}", pkg.purl(version), e.getMessage());
            return Optional.empty();
        }
        return Optional.of(new VersionRisk(pkg, version, source(), SeverityCounts.of(advisories.values()),
                new ArrayList<>(advisories.keySet()), clock.instant()));
    }

    /** Prefer the CVE alias so the same flaw from two databases is one advisory. */
    private static String identity(JsonNode vuln) {
        for (JsonNode alias : vuln.path("aliases")) {
            if (alias.asString().startsWith("CVE-")) {
                return alias.asString();
            }
        }
        return vuln.path("id").asString();
    }

    private static Severity severityOf(JsonNode vuln) {
        Optional<Severity> declared = Severity.parse(vuln.path("database_specific").path("severity").asString(""));
        if (declared.isPresent()) {
            return declared.get();
        }
        for (JsonNode affected : vuln.path("affected")) {
            Optional<Severity> eco = Severity.parse(affected.path("ecosystem_specific").path("severity").asString(""));
            if (eco.isPresent()) {
                return eco.get();
            }
        }
        // No qualitative rating published: count it, conservatively, as medium.
        return Severity.MEDIUM;
    }
}
