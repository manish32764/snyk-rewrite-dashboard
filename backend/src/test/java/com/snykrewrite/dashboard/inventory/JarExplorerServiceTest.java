package com.snykrewrite.dashboard.inventory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JarExplorerServiceTest {

    @Test
    void familyFollowsTheGroupId() {
        assertThat(JarExplorerService.family("org.springframework.boot:spring-boot-starter-web")).isEqualTo("Spring Boot");
        assertThat(JarExplorerService.family("org.springframework:spring-core")).isEqualTo("Spring Framework");
        assertThat(JarExplorerService.family("org.springframework.security:spring-security-core")).isEqualTo("Spring Security");
        assertThat(JarExplorerService.family("org.springframework.kafka:spring-kafka")).isEqualTo("Spring (other projects)");
        assertThat(JarExplorerService.family("com.fasterxml.jackson.core:jackson-databind")).isEqualTo("Jackson");
        assertThat(JarExplorerService.family("org.apache.tomcat.embed:tomcat-embed-core")).isEqualTo("Tomcat");
        assertThat(JarExplorerService.family("commons-io:commons-io")).isEqualTo("Apache Commons");
        assertThat(JarExplorerService.family("log4j:log4j")).isEqualTo("Logging");
        assertThat(JarExplorerService.family("com.alibaba.nacos:nacos-client")).isEqualTo("Nacos");
        assertThat(JarExplorerService.family("com.alibaba:fastjson")).isEqualTo("Alibaba libraries");
        // a prefix only matches at a group-id boundary
        assertThat(JarExplorerService.family("io.nettyx:foo")).isEqualTo("Other");
        assertThat(JarExplorerService.family("org.example:thing")).isEqualTo("Other");
    }

    @Test
    void keysSplitAtTheLastAt() {
        String k = JarExplorerService.key("org.example:a", "1.2.3");
        assertThat(JarExplorerService.coordOf(k)).isEqualTo("org.example:a");
        assertThat(JarExplorerService.versionOf(k)).isEqualTo("1.2.3");
    }

    @Test
    void scoreRanksCriticalAboveAnyNumberOfLowerSeverities() {
        var oneCritical = new JarExplorerService.Vulns(JarExplorerService.Source.REPORT, 1, 0, 0, 0, 1);
        var manyHigh = new JarExplorerService.Vulns(JarExplorerService.Source.REPORT, 0, 9, 9, 9, 27);
        assertThat(JarExplorerService.score(oneCritical)).isGreaterThan(JarExplorerService.score(manyHigh));
        assertThat(JarExplorerService.score(null)).isZero();
    }
}
