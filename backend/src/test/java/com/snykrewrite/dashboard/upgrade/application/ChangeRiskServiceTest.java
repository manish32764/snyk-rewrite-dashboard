package com.snykrewrite.dashboard.upgrade.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChangeRiskServiceTest {

    @Test
    void flattensYamlIntoTheKeysSpringBinds() {
        List<String> keys = ChangeRiskService.yamlKeys(List.of(
                "server:",
                "  port: 8080",
                "  tomcat:",
                "    max-threads: 200   # tuned",
                "    accesslog:",
                "      enabled: true",
                "spring:",
                "  servlet:",
                "    multipart:",
                "      max-file-size: 10MB",
                "---",
                "logging:",
                "  level:",
                "    root: info"));

        assertThat(keys).containsExactly("server.port", "server.tomcat.max-threads", "server.tomcat.accesslog.enabled",
                "spring.servlet.multipart.max-file-size", "logging.level.root");
    }

    @Test
    void readsPropertiesKeys() {
        assertThat(ChangeRiskService.propertyKeys(List.of("# c", "server.tomcat.max-threads=200", "spring.jackson.time-zone: UTC", "")))
                .containsExactly("server.tomcat.max-threads", "spring.jackson.time-zone");
    }
}
