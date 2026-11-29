package com.snykrewrite.dashboard.portfolio;

import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Translates a {@link PortfolioFilter} into a parameterised predicate over {@code project_risk_summary} (alias
 * {@code r}). Values are always bound, never concatenated, so the builder is injection-safe.
 */
final class ProjectFilterSql {

    private final String where;
    private final Map<String, Object> params;

    private ProjectFilterSql(String where, Map<String, Object> params) {
        this.where = where;
        this.params = params;
    }

    static ProjectFilterSql of(PortfolioFilter filter) {
        List<String> clauses = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        clauses.add("TRUE");
        if (filter.search() != null) {
            clauses.add("r.slug ILIKE :search");
            params.put("search", "%" + filter.search().replace("%", "\\%").replace("_", "\\_") + "%");
        }
        if (!filter.projectIds().isEmpty()) {
            clauses.add("r.project_id IN (:projectIds)");
            params.put("projectIds", filter.projectIds());
        }
        if (filter.buildTool() != null) {
            clauses.add("r.build_tool = :buildTool");
            params.put("buildTool", filter.buildTool().name());
        }
        if (filter.minSeverity() != null) {
            clauses.add(severityClause(filter.minSeverity()));
        }
        return new ProjectFilterSql(String.join(" AND ", clauses), params);
    }

    private static String severityClause(Severity min) {
        return switch (min) {
            case CRITICAL -> "r.open_critical > 0";
            case HIGH -> "(r.open_critical + r.open_high) > 0";
            case MEDIUM -> "(r.open_critical + r.open_high + r.open_medium) > 0";
            case LOW -> "(r.open_critical + r.open_high + r.open_medium + r.open_low) > 0";
        };
    }

    String where() {
        return where;
    }

    Map<String, Object> params() {
        return params;
    }

    /** Sub-select of matching project ids, for queries that start from other tables. */
    String projectIdSubquery() {
        return "SELECT r.project_id FROM project_risk_summary r WHERE " + where;
    }
}
