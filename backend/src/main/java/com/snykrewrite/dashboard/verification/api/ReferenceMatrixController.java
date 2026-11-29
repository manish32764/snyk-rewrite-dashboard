package com.snykrewrite.dashboard.verification.api;

import com.snykrewrite.dashboard.verification.application.ReferenceMatrixService;
import com.snykrewrite.dashboard.verification.application.ReferenceRunStore.Run;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** The portfolio compatibility matrix: Boot target x web server combinations, their reference runs, coverage. */
@RestController
@RequestMapping("/api")
class ReferenceMatrixController {

    private final ReferenceMatrixService matrix;

    ReferenceMatrixController(ReferenceMatrixService matrix) {
        this.matrix = matrix;
    }

    @GetMapping("/reference-matrix")
    ReferenceMatrixService.Matrix matrix() {
        return matrix.matrix();
    }

    @PostMapping("/reference-matrix/{key}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Run run(@PathVariable String key) {
        return matrix.run(key);
    }

    @PostMapping("/reference-matrix/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    List<Run> runAll() {
        return matrix.runAll();
    }

    @GetMapping("/reference-runs/{id}")
    Run get(@PathVariable long id) {
        return matrix.get(id);
    }

    @GetMapping("/projects/{id}/reference-coverage")
    Map<String, ReferenceMatrixService.Coverage> coverage(@PathVariable long id,
                                                          @org.springframework.web.bind.annotation.RequestParam(required = false) Integer java,
                                                          @org.springframework.web.bind.annotation.RequestParam(required = false) String boot) {
        return matrix.coverage(id, new com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Scenario(java, boot));
    }
}
