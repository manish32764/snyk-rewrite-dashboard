package com.snykrewrite.dashboard.advisor.api;

import com.snykrewrite.dashboard.advisor.application.CodeAgent;
import com.snykrewrite.dashboard.advisor.application.FixPlanReviewPrompt;
import com.snykrewrite.dashboard.advisor.application.FixPlanReviewService;
import com.snykrewrite.dashboard.advisor.application.FixPlanReviewStore.Review;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Claude reviews of fix plans: agent readiness, start a review, follow it. */
@RestController
@RequestMapping("/api")
class AdvisorController {

    private final FixPlanReviewService reviews;

    AdvisorController(FixPlanReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/advisor/status")
    CodeAgent.Status status() {
        return reviews.agentStatus();
    }

    record StartReview(FixPlanReviewPrompt.Scope scope) {
    }

    @PostMapping("/projects/{id}/reviews")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Review start(@PathVariable long id, @RequestBody(required = false) StartReview body) {
        return reviews.request(id, body == null || body.scope() == null ? FixPlanReviewPrompt.Scope.CURRENT_LINES : body.scope());
    }

    @GetMapping("/projects/{id}/reviews")
    List<Review> list(@PathVariable long id) {
        return reviews.list(id);
    }

    @GetMapping(value = "/projects/{id}/reviews/prompt", produces = "text/markdown;charset=UTF-8")
    String prompt(@PathVariable long id,
                  @org.springframework.web.bind.annotation.RequestParam(defaultValue = "CURRENT_LINES") FixPlanReviewPrompt.Scope scope) {
        return reviews.previewPrompt(id, scope);
    }

    @GetMapping("/reviews/{id}")
    Review get(@PathVariable long id) {
        return reviews.get(id);
    }
}
