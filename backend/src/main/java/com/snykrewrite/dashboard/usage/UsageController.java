package com.snykrewrite.dashboard.usage;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
class UsageController {

    private final DependencyAnalysisService analysis;
    private final RemovalProofService proofs;

    UsageController(DependencyAnalysisService analysis, RemovalProofService proofs) {
        this.analysis = analysis;
        this.proofs = proofs;
    }

    /** Declared dependencies the repository does not use (Maven dependency:analyze), sorted, with what removing each removes. */
    @GetMapping("/projects/{id}/unused-dependencies")
    DependencyAnalysisService.Analysis get(@PathVariable long id) {
        return analysis.get(id);
    }

    /** Runs Maven's dependency analysis for this repository now (in a copy, in the background). */
    @PostMapping("/projects/{id}/unused-dependencies/run")
    DependencyAnalysisService.Analysis run(@PathVariable long id) {
        return analysis.request(id);
    }

    /** Runs it for every repository not analysed yet ({@code all} = every repository), one after another. */
    @PostMapping("/unused-dependencies/run-all")
    Map<String, Object> runAll(@RequestParam(defaultValue = "false") boolean all) {
        return analysis.requestAll(all);
    }

    @GetMapping("/unused-dependencies/status")
    Map<String, Object> status() {
        return analysis.status();
    }

    /** "Try removing it": removes the dependency in a copy, compiles and runs the tests. */
    @PostMapping("/dependency-findings/{findingId}/prove")
    Map<String, String> prove(@PathVariable long findingId) {
        proofs.request(findingId);
        return Map.of("status", "QUEUED");
    }
}
