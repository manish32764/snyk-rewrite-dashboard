package com.snykrewrite.dashboard.inventory;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JarSearchServiceTest {

    @Test
    void sameVersionIsExactSameLineIgnoresTheLastNumber() {
        assertThat(JarSearchService.match("10.1.61", "10.1.61")).isEqualTo(JarSearchService.Match.EXACT);
        assertThat(JarSearchService.match("4.1.118.Final", "4.1.118")).isEqualTo(JarSearchService.Match.EXACT);
        assertThat(JarSearchService.match("5.2.20.RELEASE", "5.2.20")).isEqualTo(JarSearchService.Match.EXACT);
        assertThat(JarSearchService.match("10.1.58", "10.1.61")).isEqualTo(JarSearchService.Match.LINE);
        assertThat(JarSearchService.match("3.3.5", "3.3.0")).isEqualTo(JarSearchService.Match.LINE);
        assertThat(JarSearchService.match("1.5.36", "1.5")).isEqualTo(JarSearchService.Match.LINE);
        assertThat(JarSearchService.match("10.0.27", "10.1.61")).isEqualTo(JarSearchService.Match.OTHER);
        assertThat(JarSearchService.match(null, "3.3.0")).isEqualTo(JarSearchService.Match.OTHER);
    }
}
