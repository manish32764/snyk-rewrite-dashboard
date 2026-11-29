package com.snykrewrite.dashboard.repoimport;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RepoImportServiceTest {

    @Test
    void slugsFromEveryKindOfUrl() {
        assertThat(RepoImportService.slugFromUrl("https://github.com/macrozheng/mall")).isEqualTo("macrozheng/mall");
        assertThat(RepoImportService.slugFromUrl("https://github.com/macrozheng/mall.git")).isEqualTo("macrozheng/mall");
        assertThat(RepoImportService.slugFromUrl("https://github.com/macrozheng/mall/tree/master")).isEqualTo("macrozheng/mall");
        assertThat(RepoImportService.slugFromUrl("git@github.com:macrozheng/mall.git")).isEqualTo("macrozheng/mall");
        assertThat(RepoImportService.slugFromUrl("https://gitlab.example.com/team/service/")).isEqualTo("team/service");
    }

    @Test
    void neverShowsATokenToUsers() {
        String text = "fatal: https://x-access-token:ghp_abcDEF123456@github.com/a/b AUTHORIZATION: basic eHl6 github_pat_11AB_cd";
        String shown = RepoImportService.redact(text);
        assertThat(shown).doesNotContain("ghp_abcDEF123456").doesNotContain("eHl6").doesNotContain("github_pat_11AB_cd");
    }
}
