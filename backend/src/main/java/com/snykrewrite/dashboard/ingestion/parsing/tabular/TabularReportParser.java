package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.ExplicitRecommendation;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.ingestion.parsing.ParsedReport;
import com.snykrewrite.dashboard.ingestion.parsing.ProjectAttribution;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParser;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Template method for grid-shaped formats: subclasses only know how to read cells ({@link #readSheets});
 * column recognition, sheet classification and project attribution are shared.
 */
public abstract class TabularReportParser implements ReportParser {

    private final TabularRowMapper mapper = new TabularRowMapper();

    protected abstract List<TabularSheet> readSheets(ReportSource source);

    @Override
    public final ParsedReport parse(ReportSource source) {
        TabularRowMapper.Extraction extraction = new TabularRowMapper.Extraction();
        for (TabularSheet sheet : readSheets(source)) {
            mapper.map(sheet, extraction);
        }
        if (extraction.coveredTypes.isEmpty() && extraction.recommendations.isEmpty()) {
            throw new ReportParsingException(("No vulnerability table found in '%s'. A findings table needs a severity "
                    + "column plus either package + version columns, or a file path column.")
                    .formatted(source.fileName()));
        }
        Optional<String> fallback = ProjectAttribution.defaultProject(source, extraction.documentProjects);
        Supplier<String> fallbackOrFail = () -> fallback.orElseThrow(() -> ProjectAttribution.unattributed(source));

        List<NormalizedFinding> findings = extraction.findings.stream()
                .map(f -> f.projectKey() != null ? f : f.withProjectKey(fallbackOrFail.get()))
                .toList();
        List<ExplicitRecommendation> recommendations = extraction.recommendations.stream()
                .map(r -> r.projectKey() != null ? r : r.withProjectKey(fallbackOrFail.get()))
                .toList();

        // Every project in the file - and the document's own project, even if clean - was scanned for the
        // issue types whose tables the file contains.
        Map<String, Set<IssueType>> scopes = new HashMap<>();
        findings.forEach(f -> scopes.put(f.projectKey(), EnumSet.copyOf(extraction.coveredTypes)));
        if (!extraction.coveredTypes.isEmpty()) {
            fallback.ifPresent(p -> scopes.putIfAbsent(p, EnumSet.copyOf(extraction.coveredTypes)));
        }

        Map<String, String> buildTools = new HashMap<>(extraction.buildTools);
        if (extraction.documentBuildTool != null) {
            fallback.ifPresent(p -> buildTools.putIfAbsent(p, extraction.documentBuildTool));
        }
        return new ParsedReport(format(), findings, recommendations, scopes, buildTools, extraction.warnings, null);
    }
}
