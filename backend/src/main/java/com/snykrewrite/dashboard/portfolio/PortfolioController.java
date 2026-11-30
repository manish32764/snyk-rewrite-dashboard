package com.snykrewrite.dashboard.portfolio;

import com.snykrewrite.dashboard.portfolio.PortfolioViews.PackageHotspot;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.ProjectRow;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.SeverityByType;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.Summary;
import com.snykrewrite.dashboard.portfolio.PortfolioViews.TrendPoint;
import com.snykrewrite.dashboard.shared.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Portfolio dashboard API. Every endpoint binds the same {@link PortfolioFilter} from query parameters:
 * {@code search}, {@code projectIds} (repeatable or comma separated), {@code buildTool}, {@code minSeverity}.
 */
@Validated
@RestController
@RequestMapping("/api/portfolio")
class PortfolioController {

    private final PortfolioQueryService queries;

    PortfolioController(PortfolioQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/summary")
    Summary summary(PortfolioFilter filter) {
        return queries.summary(filter);
    }

    @GetMapping("/projects")
    PageResponse<ProjectRow> projects(PortfolioFilter filter,
                                      @RequestParam(defaultValue = "risk") String sort,
                                      @RequestParam(defaultValue = "0") @Min(0) int page,
                                      @RequestParam(defaultValue = "25") @Min(1) @Max(500) int size) {
        return queries.projects(filter, sort, page, size);
    }

    @GetMapping("/trend")
    List<TrendPoint> trend(PortfolioFilter filter) {
        return queries.trend(filter);
    }

    @GetMapping("/hotspots")
    List<PackageHotspot> hotspots(PortfolioFilter filter,
                                  @RequestParam(defaultValue = "15") @Min(1) @Max(5000) int limit) {
        return queries.hotspots(filter, limit);
    }

    @GetMapping("/by-type")
    List<SeverityByType> byType(PortfolioFilter filter) {
        return queries.byType(filter);
    }
}
