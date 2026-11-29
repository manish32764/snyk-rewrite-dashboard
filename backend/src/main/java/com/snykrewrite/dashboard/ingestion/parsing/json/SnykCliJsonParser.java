package com.snykrewrite.dashboard.ingestion.parsing.json;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.ingestion.parsing.ParsedReport;
import com.snykrewrite.dashboard.ingestion.parsing.ProjectAttribution;
import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParser;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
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

/**
 * {@code snyk test --json} / {@code snyk test --all-projects --json}. One object per scanned build file;
 * {@code from[]} is the dependency path, so {@code from.length == 2} means a direct dependency.
 */
@Component
@Order(20)
public class SnykCliJsonParser implements ReportParser {

    private static final List<String> SIGNATURE_KEYS = List.of("\"vulnerabilities\"", "\"dependencyCount\"",
            "\"packageManager\"", "\"uniqueCount\"", "\"displayTargetFile\"");

    private final JsonMapper json;

    public SnykCliJsonParser(JsonMapper json) {
        this.json = json;
    }

    @Override
    public ReportFormat format() {
        return ReportFormat.SNYK_CLI_JSON;
    }

    @Override
    public boolean supports(ReportSource source) {
        String prefix = source.textPrefix(8192);
        if (!(prefix.startsWith("{") || prefix.startsWith("["))) {
            return false;
        }
        // Key order varies between CLI versions ("vulnerabilities" may come last, megabytes in), so look for any
        // of the top-level keys every `snyk test --json` result carries.
        return SIGNATURE_KEYS.stream().anyMatch(prefix::contains);
    }

    @Override
    public ParsedReport parse(ReportSource source) {
        JsonNode root;
        try {
            root = json.readTree(source.content());
        } catch (JacksonException e) {
            throw new ReportParsingException("Invalid JSON in '%s': %s".formatted(source.fileName(), e.getOriginalMessage()), e);
        }
        List<JsonNode> projects = new ArrayList<>();
        if (root.isArray()) {
            root.forEach(projects::add);
        } else {
            projects.add(root);
        }

        List<NormalizedFinding> findings = new ArrayList<>();
        Map<String, Set<IssueType>> scopes = new HashMap<>();
        Map<String, String> buildTools = new HashMap<>();
        List<String> warnings = new ArrayList<>();
        for (JsonNode project : projects) {
            if (project.has("error")) {
                warnings.add("Snyk reported an error for %s: %s".formatted(
                        text(project, "path").orElse("a project"), text(project, "error").orElse("")));
                continue;
            }
            String projectKey = Optional.ofNullable(source.projectHint()).filter(s -> !s.isBlank())
                    .or(() -> ProjectAttribution.defaultProject(source, List.of()))
                    .or(() -> text(project, "projectName"))
                    .orElseThrow(() -> ProjectAttribution.unattributed(source));
            scopes.put(projectKey, Set.of(IssueType.DEPENDENCY));
            text(project, "packageManager").ifPresent(pm -> buildTools.putIfAbsent(projectKey, pm));
            String module = text(project, "displayTargetFile").map(SnykCliJsonParser::moduleOf).orElse(null);
            String ecosystem = text(project, "packageManager").map(SnykCliJsonParser::ecosystemOf).orElse("maven");
            for (JsonNode v : project.path("vulnerabilities")) {
                mapVulnerability(v, projectKey, module, ecosystem).ifPresent(findings::add);
            }
        }
        return new ParsedReport(format(), findings, List.of(), scopes, buildTools, warnings, null);
    }

    private Optional<NormalizedFinding> mapVulnerability(JsonNode v, String projectKey, String module, String ecosystem) {
        Optional<Severity> severity = text(v, "severity").flatMap(Severity::parse);
        Optional<String> packageName = text(v, "packageName");
        if (severity.isEmpty() || packageName.isEmpty()) {
            return Optional.empty();
        }
        List<String> from = strings(v.path("from"));
        List<String> fixedIn = strings(v.path("fixedIn"));
        List<String> upgradePath = strings(v.path("upgradePath"));
        String installed = text(v, "version").orElse(null);
        String id = text(v, "id").orElse(null);
        return Optional.of(NormalizedFinding.builder(IssueType.DEPENDENCY)
                .projectKey(projectKey)
                .module(module)
                .severity(severity.get())
                .title(text(v, "title").orElse(id))
                .advisoryId(id)
                .advisoryUrl(id == null ? null : "https://security.snyk.io/vuln/" + id)
                .cveIds(strings(v.path("identifiers").path("CVE")))
                .cweIds(strings(v.path("identifiers").path("CWE")))
                .cvssScore(v.path("cvssScore").isNumber() ? v.path("cvssScore").asDouble() : null)
                .pkg(PackageCoordinate.parse(packageName.get(), ecosystem))
                .installedVersion(installed)
                .fixedVersions(fixedIn)
                .recommendedVersion(FixVersionSelector.leastDisruptive(installed, fixedIn).orElse(null))
                .direct(from.size() <= 2)
                .introducedThrough(from.size() >= 2 ? from.get(1) : null)
                .upgradePath(upgradePath.size() >= 2 && !"false".equals(upgradePath.get(1))
                        ? from.get(1) + " -> " + upgradePath.get(1) : null)
                .build());
    }

    private static String moduleOf(String targetFile) {
        String normalized = targetFile.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        return slash > 0 ? normalized.substring(0, slash) : NormalizedFinding.ROOT_MODULE;
    }

    private static String ecosystemOf(String packageManager) {
        return switch (packageManager.toLowerCase()) {
            case "maven", "gradle", "sbt" -> "maven";
            case "npm", "yarn", "pnpm" -> "npm";
            case "pip", "poetry", "pipenv" -> "pypi";
            case "nuget" -> "nuget";
            case "gomodules", "golangdep" -> "golang";
            default -> "generic";
        };
    }

    static Optional<String> text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isMissingNode() || v.isNull() ? Optional.empty() : Optional.of(v.asString()).filter(s -> !s.isBlank());
    }

    static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array.isArray()) {
            array.forEach(n -> {
                if (!n.isNull()) {
                    out.add(n.asString());
                }
            });
        }
        return out;
    }
}
