package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import com.snykrewrite.dashboard.findings.domain.IssueFingerprint;
import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.ingestion.parsing.ParsedReport;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import com.snykrewrite.dashboard.shared.domain.Severity;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsvReportParserTest {

    private final CsvReportParser parser = new CsvReportParser();

    @Test
    void recognisesColumnsByAliasWhateverTheirOrderOrSpelling() {
        String csv = """
                Package;Severity;Installed Version;Fixed In;Snyk ID;CVE;Direct or transitive
                com.fasterxml.jackson.core:jackson-databind;high;2.13.5;2.18.12, 2.21.8;SNYK-JAVA-1;CVE-2026-1;Transitive
                org.bouncycastle:bcprov-jdk18on;Critical;1.80;1.85;SNYK-JAVA-2;CVE-2026-2;Direct
                """;
        ParsedReport report = parser.parse(source("acme__shop_report.csv", csv, null));

        assertThat(report.findings()).hasSize(2);
        NormalizedFinding jackson = report.findings().getFirst();
        assertThat(jackson.projectKey()).isEqualTo("acme/shop");
        assertThat(jackson.type()).isEqualTo(IssueType.DEPENDENCY);
        assertThat(jackson.severity()).isEqualTo(Severity.HIGH);
        assertThat(jackson.pkg().displayName()).isEqualTo("com.fasterxml.jackson.core:jackson-databind");
        assertThat(jackson.recommendedVersion()).isEqualTo("2.18.12");
        assertThat(jackson.direct()).isFalse();
        assertThat(report.scopes()).containsKey("acme/shop");
    }

    @Test
    void projectHintWinsOverFileName() {
        String csv = "Severity,File path,Line,Rule\nhigh,src/A.java,10,java/PT\n";
        ParsedReport report = parser.parse(source("whatever.csv", csv, "acme/api"));
        assertThat(report.findings()).singleElement().satisfies(f -> {
            assertThat(f.projectKey()).isEqualTo("acme/api");
            assertThat(f.type()).isEqualTo(IssueType.CODE);
            assertThat(f.lineNumber()).isEqualTo(10);
        });
    }

    @Test
    void fingerprintIgnoresInstalledVersionSoAnUpgradeThatStaysVulnerableKeepsTheIssue() {
        String v1 = "Repository,Package,Severity,Version,Snyk ID\nacme/x,g:a,high,1.0,SNYK-1\n";
        String v2 = "Repository,Package,Severity,Version,Snyk ID\nacme/x,g:a,high,1.1,SNYK-1\n";
        String f1 = IssueFingerprint.of(parser.parse(source("a.csv", v1, null)).findings().getFirst());
        String f2 = IssueFingerprint.of(parser.parse(source("b.csv", v2, null)).findings().getFirst());
        assertThat(f1).isEqualTo(f2);
    }

    @Test
    void refusesFilesThatCannotBeAttributedToAProject() {
        String csv = "Package,Severity,Version\ng:a,high,1.0\n";
        assertThatThrownBy(() -> parser.parse(source("export.csv", csv, null)))
                .isInstanceOf(ReportParsingException.class)
                .hasMessageContaining("which repository");
    }

    private static ReportSource source(String name, String text, String hint) {
        return new ReportSource(name, "text/csv", text.getBytes(StandardCharsets.UTF_8), hint);
    }
}
