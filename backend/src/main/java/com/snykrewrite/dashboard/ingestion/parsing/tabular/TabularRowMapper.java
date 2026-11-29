package com.snykrewrite.dashboard.ingestion.parsing.tabular;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.ingestion.parsing.ExplicitRecommendation;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.shared.domain.FixVersionSelector;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.snykrewrite.dashboard.ingestion.parsing.tabular.CanonicalColumn.*;

/**
 * Turns grids of text into normalised findings, whatever the sheet layout. Each sheet is classified by the
 * columns it carries (dependency findings, code findings, an upgrade plan, a project summary, or key/value
 * metadata); sheets that are aggregates (e.g. "Unique Vulnerabilities") lack a required column and are skipped,
 * which prevents double counting.
 */
final class TabularRowMapper {

    private static final int HEADER_SCAN_DEPTH = 15;
    /** Two is enough to try: {@link #classify} still demands a meaningful combination (e.g. Repository + Build tool). */
    private static final int MIN_RECOGNISED_COLUMNS = 2;
    private static final Set<String> CLOSED_STATUSES = Set.of("fixed", "resolved", "closed", "ignored", "patched");
    private static final Set<String> PROJECT_KEYS = Set.of("repository", "repo", "project", "projectname");
    private static final Pattern TITLE_PROJECT = Pattern.compile("report:\\s*([\\w.-]+/[\\w.-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIST_SPLIT = Pattern.compile("[,;|\\s]+");

    enum SheetKind { DEPENDENCY_FINDINGS, CODE_FINDINGS, RECOMMENDATIONS, PROJECT_SUMMARY, METADATA }

    /** Accumulates results across sheets of one file. */
    static final class Extraction {
        final List<NormalizedFinding> findings = new ArrayList<>();
        final List<ExplicitRecommendation> recommendations = new ArrayList<>();
        final Map<String, String> buildTools = new LinkedHashMap<>();
        final Set<String> documentProjects = new LinkedHashSet<>();
        final List<String> warnings = new ArrayList<>();
        final Set<IssueType> coveredTypes = java.util.EnumSet.noneOf(IssueType.class);
        String documentBuildTool;
    }

    void map(TabularSheet sheet, Extraction out) {
        Optional<HeaderMap> header = HeaderMap.detect(sheet.rows(), HEADER_SCAN_DEPTH, MIN_RECOGNISED_COLUMNS);
        SheetKind kind = header.map(TabularRowMapper::classify).orElse(SheetKind.METADATA);
        switch (kind) {
            case DEPENDENCY_FINDINGS -> mapRows(sheet, header.orElseThrow(), out, IssueType.DEPENDENCY);
            case CODE_FINDINGS -> mapRows(sheet, header.orElseThrow(), out, IssueType.CODE);
            case RECOMMENDATIONS -> mapRecommendations(sheet, header.orElseThrow(), out);
            case PROJECT_SUMMARY -> mapProjectSummary(sheet, header.orElseThrow(), out);
            case METADATA -> readMetadata(sheet, out);
        }
    }

    static SheetKind classify(HeaderMap h) {
        if (h.has(PACKAGE) && h.has(SEVERITY) && h.has(INSTALLED_VERSION)) {
            return SheetKind.DEPENDENCY_FINDINGS;
        }
        if (h.has(SEVERITY) && h.has(FILE_PATH) && !h.has(PACKAGE)) {
            return SheetKind.CODE_FINDINGS;
        }
        if (h.has(PACKAGE) && h.has(INSTALLED_VERSION) && h.has(RECOMMENDED_VERSION) && !h.has(SEVERITY)) {
            return SheetKind.RECOMMENDATIONS;
        }
        if (h.has(PROJECT) && h.has(BUILD_TOOL)) {
            return SheetKind.PROJECT_SUMMARY;
        }
        return SheetKind.METADATA;
    }

    private void mapRows(TabularSheet sheet, HeaderMap h, Extraction out, IssueType type) {
        out.coveredTypes.add(type);
        int skippedNoSeverity = 0;
        int skippedClosed = 0;
        for (int r = h.headerRow() + 1; r < sheet.rows().size(); r++) {
            List<String> row = sheet.rows().get(r);
            if (isClosed(h.value(row, STATUS))) {
                skippedClosed++;
                continue;
            }
            Optional<Severity> severity = Severity.parse(h.value(row, SEVERITY))
                    .or(() -> cvss(h.value(row, CVSS)).map(Severity::fromCvss));
            if (severity.isEmpty()) {
                if (row.stream().anyMatch(c -> c != null && !c.isBlank())) {
                    skippedNoSeverity++;
                }
                continue;
            }
            NormalizedFinding.Builder b = NormalizedFinding.builder(type)
                    .projectKey(h.value(row, PROJECT))
                    .module(h.value(row, MODULE))
                    .severity(severity.get())
                    .title(h.value(row, TITLE))
                    .cveIds(list(h.value(row, CVE)))
                    .cweIds(list(h.value(row, CWE)))
                    .cvssScore(cvss(h.value(row, CVSS)).orElse(null))
                    .ruleId(h.value(row, RULE));
            if (type == IssueType.DEPENDENCY) {
                String pkgText = h.value(row, PACKAGE);
                if (pkgText == null) {
                    continue;
                }
                String installed = h.value(row, INSTALLED_VERSION);
                // "none listed" and the like are not versions.
                List<String> fixed = list(h.value(row, FIXED_VERSIONS)).stream()
                        .filter(v -> v.chars().anyMatch(Character::isDigit))
                        .toList();
                String recommended = Optional.ofNullable(h.value(row, RECOMMENDED_VERSION))
                        .or(() -> FixVersionSelector.leastDisruptive(installed, fixed))
                        .orElse(null);
                String advisory = h.value(row, ADVISORY_ID);
                b.pkg(PackageCoordinate.parse(pkgText, "generic"))
                        .installedVersion(installed)
                        .recommendedVersion(recommended)
                        .fixedVersions(fixed)
                        .advisoryId(advisory)
                        .advisoryUrl(advisoryUrl(advisory))
                        .direct(direct(h.value(row, DIRECT)))
                        .introducedThrough(h.value(row, INTRODUCED_THROUGH))
                        .upgradePath(h.value(row, UPGRADE_PATH));
            } else {
                b.filePath(h.value(row, FILE_PATH)).lineNumber(positiveInt(h.value(row, LINE)));
            }
            out.findings.add(b.build());
        }
        if (skippedNoSeverity > 0) {
            out.warnings.add("Sheet '%s': %d rows skipped because they had no recognisable severity."
                    .formatted(sheet.name(), skippedNoSeverity));
        }
        if (skippedClosed > 0) {
            out.warnings.add("Sheet '%s': %d rows already marked fixed/ignored were not imported as open."
                    .formatted(sheet.name(), skippedClosed));
        }
    }

    private void mapRecommendations(TabularSheet sheet, HeaderMap h, Extraction out) {
        for (int r = h.headerRow() + 1; r < sheet.rows().size(); r++) {
            List<String> row = sheet.rows().get(r);
            String pkg = h.value(row, PACKAGE);
            String current = h.value(row, INSTALLED_VERSION);
            if (pkg == null || current == null) {
                continue;
            }
            out.recommendations.add(new ExplicitRecommendation(h.value(row, PROJECT), h.value(row, MODULE),
                    PackageCoordinate.parse(pkg, "generic"), current, h.value(row, RECOMMENDED_VERSION),
                    direct(h.value(row, DIRECT)), h.value(row, INTRODUCED_THROUGH)));
        }
    }

    private void mapProjectSummary(TabularSheet sheet, HeaderMap h, Extraction out) {
        for (int r = h.headerRow() + 1; r < sheet.rows().size(); r++) {
            List<String> row = sheet.rows().get(r);
            String project = h.value(row, PROJECT);
            String tool = h.value(row, BUILD_TOOL);
            if (project != null && tool != null) {
                out.buildTools.put(project, tool);
            }
        }
    }

    /** Key/value sheets ("Read Me", "Summary") may name the project and build tool. */
    private void readMetadata(TabularSheet sheet, Extraction out) {
        for (List<String> row : sheet.rows().subList(0, Math.min(40, sheet.rows().size()))) {
            List<String> cells = row.stream().filter(c -> c != null && !c.isBlank()).map(String::trim).toList();
            if (cells.isEmpty()) {
                continue;
            }
            Matcher titled = TITLE_PROJECT.matcher(cells.getFirst());
            if (titled.find()) {
                out.documentProjects.add(titled.group(1));
            }
            // Only genuine "key | value" rows; a wider row is a table header, not metadata.
            if (cells.size() == 2) {
                String key = CanonicalColumn.normalizeHeader(cells.get(0));
                if (PROJECT_KEYS.contains(key) && !cells.get(1).contains(" ")) {
                    out.documentProjects.add(cells.get(1));
                } else if ("buildtool".equals(key)) {
                    out.documentBuildTool = cells.get(1);
                }
            }
        }
    }

    private static boolean isClosed(String status) {
        return status != null && CLOSED_STATUSES.contains(status.toLowerCase(Locale.ROOT));
    }

    static List<String> list(String cell) {
        if (cell == null) {
            return List.of();
        }
        return Arrays.stream(LIST_SPLIT.split(cell)).map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private static Optional<Double> cvss(String cell) {
        if (cell == null) {
            return Optional.empty();
        }
        try {
            double v = Double.parseDouble(cell.trim());
            return v >= 0 && v <= 10 ? Optional.of(v) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static Integer positiveInt(String cell) {
        if (cell == null) {
            return null;
        }
        try {
            int v = (int) Double.parseDouble(cell.trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean direct(String cell) {
        if (cell == null) {
            return null;
        }
        String v = cell.toLowerCase(Locale.ROOT);
        if (v.startsWith("direct") || v.equals("true") || v.equals("yes")) {
            return Boolean.TRUE;
        }
        if (v.startsWith("transitive") || v.startsWith("indirect") || v.equals("false") || v.equals("no")) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static String advisoryUrl(String advisoryId) {
        return advisoryId != null && advisoryId.startsWith("SNYK-")
                ? "https://security.snyk.io/vuln/" + advisoryId
                : null;
    }
}
