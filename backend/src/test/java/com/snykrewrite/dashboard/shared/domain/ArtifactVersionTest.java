package com.snykrewrite.dashboard.shared.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ArtifactVersionTest {

    @ParameterizedTest(name = "{0} < {1}")
    @CsvSource({
            "1.0, 1.0.1",
            "2.13.5, 2.18.12",
            "9.0.83, 9.0.123",
            "4.1.101.Final, 4.1.137.Final",
            "1.0-alpha1, 1.0-beta1",
            "1.0-rc1, 1.0",
            "4.0.0-M1, 4.0.0",
            "1.0, 1.0-sp1",
            "5.3.31, 6.0.0"
    })
    void ordersLikeMaven(String lower, String higher) {
        assertThat(ArtifactVersion.of(lower)).isLessThan(ArtifactVersion.of(higher));
    }

    @Test
    void trailingZerosAndReleaseQualifiersAreInsignificant() {
        assertThat(ArtifactVersion.of("1.0.0")).isEqualByComparingTo(ArtifactVersion.of("1"));
        assertThat(ArtifactVersion.of("2.0.Final")).isEqualByComparingTo(ArtifactVersion.of("2.0"));
    }

    @Test
    void detectsPreReleasesAndMajor() {
        assertThat(ArtifactVersion.of("4.0.0-M1").isPreRelease()).isTrue();
        assertThat(ArtifactVersion.of("4.1.137.Final").isPreRelease()).isFalse();
        assertThat(ArtifactVersion.of("4.1.137.Final").major()).isEqualTo(4);
    }

    @Test
    void fixSelectorPrefersSameMajorLine() {
        assertThat(FixVersionSelector.leastDisruptive("9.0.83", List.of("11.0.25", "9.0.121", "10.1.59")))
                .contains("9.0.121");
        assertThat(FixVersionSelector.leastDisruptive("2.7.18", List.of("3.3.10", "4.0.0-M1"))).contains("3.3.10");
        assertThat(FixVersionSelector.leastDisruptive("1.0", List.of("0.9"))).isEmpty();
        assertThat(FixVersionSelector.isMajorJump("5.3.31", "6.0.0")).isTrue();
    }
}
