package com.snykrewrite.dashboard.knowledge;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
class KnowledgeController {

    private final KnowledgeService knowledge;
    private final JdbcClient jdbc;

    KnowledgeController(KnowledgeService knowledge, JdbcClient jdbc) {
        this.knowledge = knowledge;
        this.jdbc = jdbc;
    }

    record PeersRequest(@NotNull @Size(max = 150) List<KnowledgeService.StepRef> steps, boolean includeSelf) {
    }

    /** What other repositories experienced with these steps and jar versions. */
    @PostMapping("/projects/{id}/peer-evidence")
    List<KnowledgeService.StepPeers> peers(@PathVariable long id, @RequestBody @Validated PeersRequest body) {
        return knowledge.peers(id, body.steps(), body.includeSelf());
    }

    record RecordOutcome(@NotBlank String stepAction, String packageName, String toVersion,
                         @NotNull KnowledgeService.Outcome outcome, @Size(max = 2000) String detail) {
    }

    /** "We applied this step here and it worked / broke": shown to every repository that plans the same step. */
    @PostMapping("/projects/{id}/outcomes")
    Map<String, Long> record(@PathVariable long id, @RequestBody @Validated RecordOutcome body) {
        return Map.of("id", knowledge.record(id, new KnowledgeService.Record(body.stepAction(), body.packageName(),
                body.toVersion(), body.outcome(), body.detail())));
    }

    @DeleteMapping("/outcomes/{outcomeId}")
    void delete(@PathVariable long outcomeId) {
        knowledge.delete(outcomeId);
    }

    @GetMapping("/outcomes")
    List<KnowledgeService.PeerOutcome> recent(@RequestParam(defaultValue = "100") int limit) {
        return knowledge.recent(Math.min(500, limit));
    }

    record PlanBoot(@Size(max = 40) String version) {
    }

    /** Planner step 2, saved like the Java target so similar repositories can reuse the decision. */
    @PutMapping("/projects/{id}/target-boot")
    Map<String, String> planBoot(@PathVariable long id, @RequestBody PlanBoot body) {
        String v = body.version() == null || body.version().isBlank() ? null : body.version().trim();
        jdbc.sql("UPDATE project SET target_boot_version = ?, updated_at = now() WHERE id = ?").params(v, id).update();
        return Collections.singletonMap("version", v);
    }
}
