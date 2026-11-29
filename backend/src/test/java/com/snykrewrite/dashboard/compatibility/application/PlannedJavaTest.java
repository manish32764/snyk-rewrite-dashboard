package com.snykrewrite.dashboard.compatibility.application;

import com.snykrewrite.dashboard.compatibility.application.CompatibilityFindingStore.StoredFinding;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PlannedJavaTest {

    private static StoredFinding javaBlocker() {
        return new StoredFinding(1, "JDK_LEVEL_TOO_HIGH", "BLOCKER", "Java 17 > 11", "needs 17", null,
                Map.of("requiredRelease", 17, "projectRelease", 11));
    }

    @Test
    void aJavaRequirementThePlanMeetsIsNoBlocker() {
        List<StoredFinding> adjusted = PlannedJava.apply(List.of(javaBlocker()), 21);

        assertThat(adjusted).singleElement().satisfies(f -> {
            assertThat(f.severity()).isEqualTo("INFO");
            assertThat(f.detail()).contains("moves it to Java 21");
        });
        assertThat(PlannedJava.verdict("BREAKING", adjusted)).isEqualTo("COMPATIBLE");
    }

    @Test
    void stillBlocksWhenThePlanStaysBelowIt() {
        List<StoredFinding> adjusted = PlannedJava.apply(List.of(javaBlocker()), 11);

        assertThat(adjusted.getFirst().severity()).isEqualTo("BLOCKER");
        assertThat(PlannedJava.verdict("BREAKING", adjusted)).isEqualTo("BREAKING");
    }

    @Test
    void otherFindingsKeepTheirWeight() {
        StoredFinding removed = new StoredFinding(2, "REMOVED_MEMBER_USED_BY_DEPENDENCY", "MAJOR", "x", "y", null, Map.of());
        List<StoredFinding> adjusted = PlannedJava.apply(List.of(javaBlocker(), removed), 17);

        assertThat(PlannedJava.verdict("BREAKING", adjusted)).isEqualTo("REVIEW");
    }
}
