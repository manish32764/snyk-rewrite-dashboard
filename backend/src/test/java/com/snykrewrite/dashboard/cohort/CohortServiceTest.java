package com.snykrewrite.dashboard.cohort;

import com.snykrewrite.dashboard.shared.domain.SeverityCounts;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CohortServiceTest {

    private static CohortService.Repo repo(long id, String boot, int java, Set<Long> advisories) {
        return new CohortService.Repo(id, "r" + id, java, null, null, boot, 17, "3.5.14", new SeverityCounts(0, 1, 0, 0),
                new SeverityCounts(0, 1, 0, 0), 0, 0, advisories, Set.of(), Set.of());
    }

    @Test
    void jaccardIsSharedOverUnion() {
        assertThat(CohortService.jaccard(Set.of(1, 2, 3), Set.of(2, 3, 4))).isEqualTo(0.5);
        assertThat(CohortService.jaccard(Set.of(), Set.of())).isZero();
    }

    @Test
    void sameBootLineAndSameVulnerabilitiesAreOneCohortAcrossMajorsNever() {
        var a = repo(1, "2.7.18", 8, Set.of(1L, 2L, 3L, 4L));
        var b = repo(2, "2.7.11", 8, Set.of(1L, 2L, 3L, 5L));
        // Identical vulnerabilities but Spring Boot 3: a different migration, never the same cohort.
        var c = repo(3, "3.2.5", 8, Set.of(1L, 2L, 3L, 4L));
        List<CohortService.Repo> list = List.of(a, b, c);
        double[][] sim = new double[3][3];
        for (int i = 0; i < 3; i++) {
            for (int k = 0; k < 3; k++) {
                sim[i][k] = i == k ? 1 : CohortService.similarity(list.get(i), list.get(k)).total();
            }
        }

        assertThat(CohortService.similarity(a, b).total()).isGreaterThan(CohortService.THRESHOLD);
        assertThat(CohortService.cluster(list, sim)).containsExactlyInAnyOrder(List.of(0, 1), List.of(2));
    }

    @Test
    void versionsOnOneReleaseLineCountAsTheSameJar() {
        var a = new CohortService.Repo(1, "a", 11, null, null, "2.7.2", 17, "3.5.14", new SeverityCounts(0, 1, 0, 0),
                new SeverityCounts(0, 1, 0, 0), 0, 0, Set.of(), Set.of("com.fasterxml.jackson.core:jackson-databind@2.13.3", "io.netty:netty-handler@4.1.79.Final"), Set.of());
        var b = new CohortService.Repo(2, "b", 11, null, null, "2.7.18", 17, "3.5.14", new SeverityCounts(0, 1, 0, 0),
                new SeverityCounts(0, 1, 0, 0), 0, 0, Set.of(), Set.of("com.fasterxml.jackson.core:jackson-databind@2.13.5", "io.netty:netty-handler@4.2.1.Final"), Set.of());

        // jackson 2.13.3 / 2.13.5: same line, shared. netty 4.1 / 4.2: different lines, not shared. 1 of 3.
        assertThat(CohortService.similarity(a, b).jars()).isEqualTo(1.0 / 3);
    }

    @Test
    void javaCanBeLeftOutOrJudgedByTheSpringBoot3Gate() {
        var a = repo(1, "2.7.18", 11, Set.of(1L));
        var b = repo(2, "2.7.10", 8, Set.of(1L));
        var c = repo(3, "2.7.10", 17, Set.of(1L));
        var noJava = new SimilaritySettings(0.4, 0.2, 0.3, 0.1, "RELEASE_LINE", false, "DISTANCE", 0.6, 0.6, 0.42, true);
        var band = new SimilaritySettings(0.4, 0.2, 0.3, 0.1, "RELEASE_LINE", true, "BAND", 0.6, 0.6, 0.42, true);

        // Same Boot line: without Java the platform part is the Boot part alone.
        assertThat(CohortService.similarity(a, b, noJava).platform()).isEqualTo(1.0);
        // Band: 11 and 8 are both below 17 (same side), 11 and 17 are not.
        assertThat(CohortService.javaScore(a, b, band)).isEqualTo(1.0);
        assertThat(CohortService.javaScore(a, c, band)).isEqualTo(0.0);
        // Distance (default): 11 vs 8 = 1 - 3/9.
        assertThat(CohortService.javaScore(a, b, SimilaritySettings.DEFAULTS)).isCloseTo(2.0 / 3, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void weightsAreNormalisedToOne() {
        var s = new SimilaritySettings(2, 1, 1, 0, "x", true, "y", 0.6, 0.6, 0.42, true).normalised();
        assertThat(s.weightVulnerabilities() + s.weightJars() + s.weightPlatform() + s.weightCode()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(0.002));
        assertThat(s.jarMatch()).isEqualTo("RELEASE_LINE");
        assertThat(s.javaRule()).isEqualTo("DISTANCE");
    }

    @Test
    void unrelatedRepositoriesStayApart() {
        var a = repo(1, null, 8, Set.of(1L, 2L));
        var b = repo(2, null, 21, Set.of(7L, 8L));
        assertThat(CohortService.similarity(a, b).total()).isLessThan(CohortService.THRESHOLD);
    }
}
