package com.snykrewrite.dashboard.code;

import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
class CodeController {

    private final CodeIssueService codeIssues;
    private final ChangeSetService changeSets;

    CodeController(CodeIssueService codeIssues, ChangeSetService changeSets) {
        this.codeIssues = codeIssues;
        this.changeSets = changeSets;
    }

    /** Snyk Code findings grouped by rule, with the flagged lines and Snyk's fix guidance. */
    @GetMapping("/projects/{id}/code-issues")
    CodeIssueService.Overview codeIssues(@PathVariable long id) {
        return codeIssues.overview(id);
    }

    record ChangeSetRequest(@NotNull ChangeSetService.Kind kind, Integer java, String boot, List<String> skip, List<Long> issueIds) {
    }

    /** Claude writes the code changes (upgrade decisions, or fixes for Snyk Code issues) on a disposable copy. */
    @PostMapping("/projects/{id}/change-sets")
    ChangeSetService.ChangeSet create(@PathVariable long id, @RequestBody @Validated ChangeSetRequest body) {
        return body.kind() == ChangeSetService.Kind.UPGRADE
                ? changeSets.upgrade(id, new ChangeSetService.UpgradeRequest(body.java(), body.boot(), body.skip()))
                : changeSets.codeFix(id, body.issueIds());
    }

    @GetMapping("/projects/{id}/change-sets")
    List<ChangeSetService.ChangeSet> list(@PathVariable long id) {
        return changeSets.list(id);
    }

    @GetMapping("/change-sets/{csId}")
    ChangeSetService.ChangeSet get(@PathVariable long csId) {
        return changeSets.get(csId);
    }

    /** The patch: {@code git apply change-set-N.patch} in the repository. */
    @GetMapping("/change-sets/{csId}/patch")
    ResponseEntity<String> patch(@PathVariable long csId) {
        String patch = changeSets.patch(csId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"change-set-" + csId + ".patch\"")
                .contentType(new MediaType("text", "x-diff", java.nio.charset.StandardCharsets.UTF_8))
                .body(patch == null ? "" : patch);
    }
}
