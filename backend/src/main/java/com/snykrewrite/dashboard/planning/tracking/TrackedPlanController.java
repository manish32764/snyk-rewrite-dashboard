package com.snykrewrite.dashboard.planning.tracking;

import com.snykrewrite.dashboard.planning.application.RemediationPlanService.PlanRequest;
import com.snykrewrite.dashboard.planning.tracking.TrackedPlanService.Detail;
import com.snykrewrite.dashboard.planning.tracking.TrackedPlanService.Summary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/plans")
class TrackedPlanController {

    private final TrackedPlanService plans;

    TrackedPlanController(TrackedPlanService plans) {
        this.plans = plans;
    }

    record SavePlan(@NotBlank @Size(max = 120) String name, @NotNull PlanRequest request) {
    }

    record ChangeStatus(@NotNull ItemStatus status) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Summary save(@RequestBody @Valid SavePlan body) {
        return plans.save(body.name(), body.request());
    }

    @GetMapping
    List<Summary> list() {
        return plans.list();
    }

    @GetMapping("/{id}")
    Detail detail(@PathVariable long id) {
        return plans.detail(id);
    }

    @PatchMapping("/{id}/items/{itemId}")
    Summary setStatus(@PathVariable long id, @PathVariable long itemId, @RequestBody @Valid ChangeStatus body) {
        return plans.setStatus(id, itemId, body.status());
    }

    @PostMapping("/{id}/refresh")
    Summary refresh(@PathVariable long id) {
        return plans.refresh(id, "REFRESH");
    }

    @PostMapping("/{id}/replan")
    @ResponseStatus(HttpStatus.CREATED)
    Summary replan(@PathVariable long id) {
        return plans.replan(id);
    }

    @PostMapping("/{id}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@PathVariable long id) {
        plans.archive(id);
    }
}
