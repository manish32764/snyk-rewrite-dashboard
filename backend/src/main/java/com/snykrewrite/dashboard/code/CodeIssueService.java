package com.snykrewrite.dashboard.code;

import com.snykrewrite.dashboard.project.application.ProjectService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Snyk Code (SAST) findings of a repository, grouped by rule, with the flagged line and Snyk's fix guidance. */
@Service
public class CodeIssueService {

    public record Line(int number, String text, boolean flagged) {
    }

    public record CodeIssue(long id, String severity, String file, Integer line, List<Line> snippet) {
    }

    public record RuleGroup(String ruleId, String title, String cwe, String severity, boolean tests, String risk, String fix,
                            int count, int files, List<CodeIssue> issues) {
    }

    public record Overview(int open, int inProduction, int inTests, Map<String, Integer> bySeverity, List<RuleGroup> rules,
                           boolean sourcesFound) {
    }

    private static final List<String> ORDER = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW");

    private final JdbcClient jdbc;
    private final ProjectService projects;

    CodeIssueService(JdbcClient jdbc, ProjectService projects) {
        this.jdbc = jdbc;
        this.projects = projects;
    }

    record Row(long id, String rule, String title, String severity, String file, Integer line) {
    }

    public Overview overview(long projectId) {
        Optional<Path> root = projects.locateWorkspace(projects.get(projectId));
        List<Row> rows = rows(projectId, null);
        Map<String, List<Row>> byRule = new LinkedHashMap<>();
        rows.forEach(r -> byRule.computeIfAbsent(r.rule() == null ? r.title() : r.rule(), k -> new ArrayList<>()).add(r));
        Map<String, List<String>> fileCache = new HashMap<>();
        List<RuleGroup> groups = new ArrayList<>();
        byRule.forEach((rule, list) -> {
            SnykCodeRules.Rule info = SnykCodeRules.of(rule);
            boolean tests = list.stream().allMatch(r -> SnykCodeRules.inTests(rule, r.file()));
            String sev = list.stream().map(Row::severity).min(Comparator.comparingInt(ORDER::indexOf)).orElse("LOW");
            List<CodeIssue> issues = list.stream().map(r -> new CodeIssue(r.id(), r.severity(), r.file(), r.line(),
                    snippet(root.orElse(null), r.file(), r.line(), fileCache))).toList();
            groups.add(new RuleGroup(rule, list.get(0).title(), info == null ? null : info.cwe(), sev, tests,
                    info == null ? null : info.risk(), info == null ? null : info.fix(), list.size(),
                    (int) list.stream().map(Row::file).distinct().count(), issues));
        });
        groups.sort(Comparator.comparing(RuleGroup::tests).thenComparingInt(g -> ORDER.indexOf(g.severity()))
                .thenComparingInt(g -> -g.count()));
        Map<String, Integer> sev = new LinkedHashMap<>();
        ORDER.forEach(s -> sev.put(s, (int) rows.stream().filter(r -> s.equals(r.severity())).count()));
        int inTests = (int) rows.stream().filter(r -> SnykCodeRules.inTests(r.rule(), r.file())).count();
        return new Overview(rows.size(), rows.size() - inTests, inTests, sev, groups, root.isPresent());
    }

    /** The issues Claude is asked to fix, with Snyk's guidance per rule. */
    public List<Map<String, Object>> forFix(long projectId, List<Long> ids) {
        return rows(projectId, ids).stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("issueId", r.id());
            m.put("rule", r.rule());
            m.put("title", r.title());
            m.put("severity", r.severity());
            m.put("file", r.file());
            m.put("line", r.line());
            SnykCodeRules.Rule info = SnykCodeRules.of(r.rule());
            if (info != null) {
                m.put("fix", info.fix());
            }
            return m;
        }).toList();
    }

    private List<Row> rows(long projectId, List<Long> ids) {
        return jdbc.sql("""
                        SELECT id, rule_id, title, severity, file_path, line_number FROM issue
                         WHERE project_id = ? AND issue_type = 'CODE' AND status = 'OPEN' AND (? OR id = ANY(?))
                         ORDER BY file_path, line_number
                        """)
                .params(projectId, ids == null, ids == null ? new Long[0] : ids.toArray(Long[]::new))
                .query((rs, n) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6) == null ? null : rs.getInt(6))).list();
    }

    private static List<Line> snippet(Path root, String file, Integer line, Map<String, List<String>> cache) {
        if (root == null || file == null || line == null) {
            return List.of();
        }
        List<String> lines = cache.computeIfAbsent(file, f -> {
            Path p = root.resolve(f).normalize();
            if (!p.startsWith(root) || !Files.isRegularFile(p)) {
                return List.of();
            }
            try {
                return Files.readAllLines(p, StandardCharsets.UTF_8);
            } catch (IOException e) {
                try {
                    return Files.readAllLines(p, StandardCharsets.ISO_8859_1);
                } catch (IOException ex) {
                    return List.of();
                }
            }
        });
        List<Line> out = new ArrayList<>();
        for (int i = Math.max(1, line - 2); i <= Math.min(lines.size(), line + 2); i++) {
            String text = lines.get(i - 1);
            out.add(new Line(i, text.length() > 240 ? text.substring(0, 240) + "…" : text, i == line));
        }
        return out;
    }
}
