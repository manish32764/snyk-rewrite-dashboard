package com.snykrewrite.dashboard.verification.application;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TwinAppTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void specKeepsSafeSettingsAndDropsSecretsUrlsAndOversizedProbes() {
        var spec = TwinApp.spec(json.readTree("""
                {"springBootVersion": "3.5.14", "module": "mall-admin",
                 "dependencies": [{"groupId": "com.fasterxml.jackson.datatype", "artifactId": "jackson-datatype-jsr310", "version": null},
                                  {"groupId": "bad group", "artifactId": "x", "version": "1"}],
                 "excludeAutoConfiguration": ["org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration", "rm -rf /"],
                 "properties": {"spring.servlet.multipart.max-file-size": "10MB", "spring.datasource.password": "root",
                                "spring.redis.host": "redis://10.0.0.1", "jwt.secret": "abc"},
                 "probes": [{"name": "upload under limit", "kind": "MULTIPART", "size": 9000000, "expectStatus": 200},
                            {"name": "huge", "kind": "MULTIPART", "size": 900000000, "expectStatus": 200}],
                 "notes": "n"}
                """));
        assertThat(spec.dependencies()).extracting(d -> d.get("artifactId")).containsExactly("jackson-datatype-jsr310");
        assertThat(spec.excludes()).containsExactly("org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration");
        assertThat(spec.properties()).containsOnlyKeys("spring.servlet.multipart.max-file-size");
        assertThat(spec.probes()).extracting(TwinApp.Probe::name).containsExactly("Application responds", "upload under limit");
        assertThat(spec.dropped()).isNotEmpty();
    }
}
