package com.snykrewrite.dashboard.compatibility.api;

import com.snykrewrite.dashboard.compatibility.application.CompatibilityAnalysisService;
import com.snykrewrite.dashboard.compatibility.application.CompatibilityAnalysisService.AnalysisDetail;
import com.snykrewrite.dashboard.compatibility.application.CompatibilityAnalysisService.AnalysisView;
import com.snykrewrite.dashboard.shared.domain.PackageCoordinate;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class CompatibilityController {

    private final CompatibilityAnalysisService service;

    CompatibilityController(CompatibilityAnalysisService service) {
        this.service = service;
    }

    record AnalysisRequest(
            @NotBlank @Pattern(regexp = "[\\w.\\-]+:[\\w.\\-]+", message = "use groupId:artifactId") String packageName,
            @NotBlank @Pattern(regexp = "[\\w.+\\-]+") String fromVersion,
            @NotBlank @Pattern(regexp = "[\\w.+\\-]+") String toVersion,
            Boolean force) {
    }

    @PostMapping("/projects/{projectId}/compatibility")
    @ResponseStatus(HttpStatus.ACCEPTED)
    AnalysisView request(@PathVariable long projectId, @RequestBody @Valid AnalysisRequest body) {
        return service.request(projectId, PackageCoordinate.parse(body.packageName(), "maven"),
                body.fromVersion(), body.toVersion(), Boolean.TRUE.equals(body.force()));
    }

    @PostMapping("/projects/{projectId}/compatibility/plan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    List<AnalysisView> requestPlan(@PathVariable long projectId, @RequestParam(defaultValue = "false") boolean force) {
        return service.requestPlan(projectId, force);
    }

    @GetMapping("/projects/{projectId}/compatibility")
    List<AnalysisView> list(@PathVariable long projectId) {
        return service.forProject(projectId);
    }

    @GetMapping("/compatibility/{id}")
    AnalysisDetail detail(@PathVariable long id) {
        return service.detail(id);
    }
}
