package com.snykrewrite.dashboard.planning.api;

import com.snykrewrite.dashboard.planning.application.RemediationPlanService;
import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanRequest;
import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanView;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Computes a phased remediation plan for the whole portfolio or selected repositories. Read-only. */
@RestController
@RequestMapping("/api/plan")
class PlanController {

    private final RemediationPlanService plans;

    PlanController(RemediationPlanService plans) {
        this.plans = plans;
    }

    @PostMapping
    PlanView plan(@RequestBody PlanRequest request) {
        return plans.plan(request);
    }
}
