package com.snykrewrite.dashboard.compatibility.domain;

import com.snykrewrite.dashboard.project.domain.ProjectSlug;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VerdictTest {

    @Test
    void blockerBreaksMajorNeedsReviewOtherwiseCompatible() {
        assertThat(Verdict.from(List.of(finding(FindingSeverity.INFO), finding(FindingSeverity.BLOCKER))))
                .isEqualTo(Verdict.BREAKING);
        assertThat(Verdict.from(List.of(finding(FindingSeverity.MAJOR), finding(FindingSeverity.MINOR))))
                .isEqualTo(Verdict.REVIEW);
        assertThat(Verdict.from(List.of(finding(FindingSeverity.MINOR)))).isEqualTo(Verdict.COMPATIBLE);
        assertThat(Verdict.from(List.of())).isEqualTo(Verdict.COMPATIBLE);
    }

    @Test
    void projectSlugNormalisesFolderNamesUrlsAndFileNames() {
        assertThat(ProjectSlug.of("1024-lab__smart-admin").value()).isEqualTo("1024-lab/smart-admin");
        assertThat(ProjectSlug.of("https://github.com/DSpace/DSpace.git").value()).isEqualTo("DSpace/DSpace");
        assertThat(ProjectSlug.fromFileName("YunaiV__ruoyi-vue-pro_Snyk_Report.xlsx"))
                .map(ProjectSlug::value).contains("YunaiV/ruoyi-vue-pro");
    }

    private static FindingDraft finding(FindingSeverity severity) {
        return new FindingDraft(FindingKind.API_REMOVED_UNUSED, severity, "x", "y", null, Map.of());
    }
}
