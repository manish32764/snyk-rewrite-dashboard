package com.snykrewrite.dashboard.inventory;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class SnykVersionVulnsServiceTest {

    @Test
    void readsEveryAdvisoryWithItsSeverityFromASnykVersionPage() throws Exception {
        String html = new String(Objects.requireNonNull(getClass().getResourceAsStream("/snyk/logback-core-1.2.13.html")).readAllBytes(),
                StandardCharsets.UTF_8);

        var vulns = SnykVersionVulnsService.parse(html);

        assertThat(vulns).hasSize(7);
        assertThat(vulns).allMatch(v -> v.id().startsWith("SNYK-JAVA-CHQOSLOGBACK-") && !v.title().isBlank());
        assertThat(vulns).extracting(SnykVersionVulnsService.Vuln::severity).allMatch(s -> s.matches("CRITICAL|HIGH|MEDIUM|LOW"));
        assertThat(vulns).filteredOn(v -> v.id().equals("SNYK-JAVA-CHQOSLOGBACK-8539865")).singleElement()
                .satisfies(v -> {
                    assertThat(v.severity()).isEqualTo("LOW");
                    assertThat(v.title()).isEqualTo("Server-side Request Forgery (SSRF)");
                });
    }

    @Test
    void versionPagesAreSnykPackagePages() {
        assertThat(SnykVersionVulnsService.url("ch.qos.logback:logback-core", "1.2.13"))
                .isEqualTo("https://security.snyk.io/package/maven/ch.qos.logback%3Alogback-core/1.2.13");
    }
}
