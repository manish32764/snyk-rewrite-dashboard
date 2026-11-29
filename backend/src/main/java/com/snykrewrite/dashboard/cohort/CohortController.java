package com.snykrewrite.dashboard.cohort;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class CohortController {

    private final CohortService cohorts;
    private final SimilarityDetailService details;

    CohortController(CohortService cohorts, SimilarityDetailService details) {
        this.cohorts = cohorts;
        this.details = details;
    }

    @GetMapping("/similarity/settings")
    SimilaritySettings settings() {
        return cohorts.settings();
    }

    /** Changes how similarity is calculated and recomputes every cohort and score; returns the new portfolio. */
    @org.springframework.web.bind.annotation.PutMapping("/similarity/settings")
    CohortService.Portfolio saveSettings(@org.springframework.web.bind.annotation.RequestBody SimilaritySettings body) {
        return cohorts.saveSettings(body);
    }

    /** How similar every member of a cohort is to every other member. */
    @GetMapping("/portfolio/cohorts/{rank}/similarity")
    SimilarityDetailService.CohortMatrix cohortSimilarity(@PathVariable int rank) {
        return details.cohort(rank);
    }

    /** The full math of one pair: every count and list behind its similarity score. */
    @GetMapping("/similarity/pair")
    SimilarityDetailService.Pair pair(@RequestParam long a, @RequestParam long b) {
        return details.pair(a, b);
    }

    /** Cohorts of similar repositories in the order to migrate them (pilot first), with the method used. */
    @GetMapping("/portfolio/cohorts")
    CohortService.Portfolio cohorts(@RequestParam(defaultValue = "false") boolean refresh) {
        return cohorts.portfolio(refresh);
    }

    /** The repositories most similar to this one, with why, and what they decided. */
    @GetMapping("/projects/{id}/similar")
    List<CohortService.Similar> similar(@PathVariable long id, @RequestParam(defaultValue = "8") int limit) {
        return cohorts.similar(id, Math.min(1000, limit));
    }
}
