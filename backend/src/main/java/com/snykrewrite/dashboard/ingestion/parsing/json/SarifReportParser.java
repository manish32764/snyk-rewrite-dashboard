package com.snykrewrite.dashboard.ingestion.parsing.json;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.ingestion.parsing.ParsedReport;
import com.snykrewrite.dashboard.ingestion.parsing.ProjectAttribution;
import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParser;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import com.snykrewrite.dashboard.shared.domain.Severity;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.snykrewrite.dashboard.ingestion.parsing.json.SnykCliJsonParser.strings;
import static com.snykrewrite.dashboard.ingestion.parsing.json.SnykCliJsonParser.text;

/** SARIF 2.1.0 static-analysis results (Snyk Code and any other SARIF producer). */
@Component
@Order(10)
public class SarifReportParser implements ReportParser {

    private final JsonMapper json;

    public SarifReportParser(JsonMapper json) {
        this.json = json;
    }

    @Override
    public ReportFormat format() {
        return ReportFormat.SARIF;
    }

    @Override
    public boolean supports(ReportSource source) {
        String prefix = source.textPrefix(4096);
        return prefix.startsWith("{") && prefix.contains("\"runs\"")
                && (prefix.contains("sarif") || source.hasExtension(".sarif", ".sarif.json"));
    }

    @Override
    public ParsedReport parse(ReportSource source) {
        JsonNode root;
        try {
            root = json.readTree(source.content());
        } catch (JacksonException e) {
            throw new ReportParsingException("Invalid SARIF in '%s': %s".formatted(source.fileName(), e.getOriginalMessage()), e);
        }
        String projectKey = ProjectAttribution.defaultProject(source, List.of())
                .orElseThrow(() -> ProjectAttribution.unattributed(source));

        List<NormalizedFinding> findings = new ArrayList<>();
        for (JsonNode run : root.path("runs")) {
            Map<String, JsonNode> rules = new HashMap<>();
            for (JsonNode rule : run.path("tool").path("driver").path("rules")) {
                text(rule, "id").ifPresent(id -> rules.put(id, rule));
            }
            for (JsonNode result : run.path("results")) {
                String ruleId = text(result, "ruleId").orElse(null);
                JsonNode rule = ruleId == null ? null : rules.get(ruleId);
                Optional<Severity> severity = text(result, "level").flatMap(Severity::parse)
                        .or(() -> rule == null ? Optional.empty()
                                : text(rule.path("defaultConfiguration"), "level").flatMap(Severity::parse));
                if (severity.isEmpty()) {
                    continue;
                }
                JsonNode location = result.path("locations").path(0).path("physicalLocation");
                String title = rule == null ? ruleId : text(rule.path("shortDescription"), "text")
                        .or(() -> text(rule, "name")).orElse(ruleId);
                findings.add(NormalizedFinding.builder(IssueType.CODE)
                        .projectKey(projectKey)
                        .severity(severity.get())
                        .title(title)
                        .ruleId(ruleId)
                        .cweIds(rule == null ? List.of() : strings(rule.path("properties").path("cwe")))
                        .filePath(text(location.path("artifactLocation"), "uri").orElse(null))
                        .lineNumber(location.path("region").path("startLine").isNumber()
                                ? location.path("region").path("startLine").asInt() : null)
                        .build());
            }
        }
        return new ParsedReport(format(), findings, List.of(), Map.of(projectKey, Set.of(IssueType.CODE)),
                Map.of(), List.of(), null);
    }
}
