package com.snykrewrite.dashboard.project.api;

import com.snykrewrite.dashboard.project.application.SourceSnippetService;
import com.snykrewrite.dashboard.project.application.SourceSnippetService.Snippet;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Code preview for a location inside a project's workspace (path relative to the repository root). */
@Validated
@RestController
class SourceSnippetController {

    private final SourceSnippetService snippets;

    SourceSnippetController(SourceSnippetService snippets) {
        this.snippets = snippets;
    }

    @GetMapping("/api/projects/{id}/source")
    Snippet snippet(@PathVariable long id,
                    @RequestParam String path,
                    @RequestParam @Min(1) int line,
                    @RequestParam(defaultValue = "6") @Min(0) @Max(30) int context) {
        return snippets.read(id, path, line, context);
    }
}
