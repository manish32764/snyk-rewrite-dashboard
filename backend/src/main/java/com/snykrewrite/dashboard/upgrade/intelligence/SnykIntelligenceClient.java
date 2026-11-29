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
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Adapter for the Snyk REST API endpoint "List issues for a package":
 * {@code GET /rest/orgs/{org_id}/packages/{purl}/issues?version=...}.
 * <p>
 * Snyk identifies a package version by its <b>Package URL</b>, e.g.
 * {@code pkg:maven/com.fasterxml.jackson.core/jackson-databind@2.13.5} - the same group:artifact:version a
 * Maven or Gradle build uses, just in purl syntax. The whole purl is one URL path segment, so it is fully encoded.
 */
@Component
@Order(1)
class SnykIntelligenceClient implements VulnerabilityIntelligence {

    private static final Logger log = LoggerFactory.getLogger(SnykIntelligenceClient.class);

    private final HttpClient http;
    private final JsonMapper json;
    private final DashboardProperties.Intelligence.Snyk config;
    private final Clock clock;

    SnykIntelligenceClient(HttpClient http, JsonMapper json, DashboardProperties properties, Clock clock) {
        this.http = http;
        this.json = json;
        this.config = properties.intelligence().snyk();
        this.clock = clock;
    }

    @Override
    public IntelligenceSource source() {
        return IntelligenceSource.SNYK;
    }

    @Override
    public boolean isEnabled() {
        return config.isConfigured();
    }

    @Override
    public Optional<VersionRisk> assess(PackageCoordinate pkg, String version) {
        if (!isEnabled()) {
            return Optional.empty();
        }
        String purl = URLEncoder.encode(pkg.purl(null) + "@" + version, StandardCharsets.UTF_8);
        String next = "%s/orgs/%s/packages/%s/issues?version=%s&limit=1000"
                .formatted(config.baseUrl(), config.orgId(), purl, config.apiVersion());
        Map<String, Severity> advisories = new LinkedHashMap<>();
        try {
            for (int page = 0; next != null && page < 10; page++) {
                HttpRequest request = HttpRequest.newBuilder(URI.create(next))
                        .timeout(Duration.ofSeconds(20))
                        .header("Authorization", "token " + config.token())
                        .header("Accept", "application/vnd.api+json")
                        .GET().build();
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 404) {
                    return Optional.empty(); // package unknown to Snyk
                }
                if (response.statusCode() != 200) {
                    log.warn("Snyk returned {} for {}", response.statusCode(), pkg.purl(version));
                    return Optional.empty();
                }
                JsonNode root = json.readTree(response.body());
                for (JsonNode issue : root.path("data")) {
                    JsonNode attributes = issue.path("attributes");
                    advisories.putIfAbsent(identity(issue), severityOf(attributes));
                }
                String link = root.path("links").path("next").asString("");
                next = link.isBlank() ? null : (link.startsWith("http") ? link : config.baseUrl().resolve(link).toString());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Snyk lookup failed for {}: {}", pkg.purl(version), e.getMessage());
            return Optional.empty();
        }
        return Optional.of(new VersionRisk(pkg, version, source(), SeverityCounts.of(advisories.values()),
                new ArrayList<>(advisories.keySet()), clock.instant()));
    }

    private static String identity(JsonNode issue) {
        for (JsonNode problem : issue.path("attributes").path("problems")) {
            String id = problem.path("id").asString("");
            if (id.startsWith("CVE-")) {
                return id;
            }
        }
        return issue.path("id").asString();
    }

    private static Severity severityOf(JsonNode attributes) {
        return Severity.parse(attributes.path("effective_severity_level").asString(""))
                .or(() -> Severity.parse(attributes.path("severities").path(0).path("level").asString("")))
                .orElse(Severity.MEDIUM);
    }
}
