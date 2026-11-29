package com.snykrewrite.dashboard.verification.api;

import com.snykrewrite.dashboard.verification.application.VerificationService;
import com.snykrewrite.dashboard.verification.application.VerificationStore.Run;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Proving fix-plan steps: twin app check and sandbox build. */
@RestController
@RequestMapping("/api")
class VerificationController {

    private final VerificationService verifications;

    VerificationController(VerificationService verifications) {
        this.verifications = verifications;
    }

    record StartVerification(@NotBlank String groupId, @NotNull VerificationService.Kind kind, Integer java, String boot) {
    }

    @PostMapping("/projects/{id}/verifications")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Run start(@PathVariable long id, @RequestBody @Valid StartVerification body) {
        return verifications.request(id, body.groupId(), body.kind(),
                new com.snykrewrite.dashboard.upgrade.application.UpgradeGroupService.Scenario(body.java(), body.boot()));
    }

    @GetMapping("/projects/{id}/verifications")
    List<Run> list(@PathVariable long id) {
        return verifications.list(id);
    }

    @GetMapping("/verifications/{id}")
    Run get(@PathVariable long id) {
        return verifications.get(id);
    }
}
