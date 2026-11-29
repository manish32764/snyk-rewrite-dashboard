package com.snykrewrite.dashboard.worklist;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Repositories being worked on. */
@RestController
@RequestMapping("/api")
class InProgressController {

    private final InProgressService service;

    InProgressController(InProgressService service) {
        this.service = service;
    }

    record MarkRequest(String note) {
    }

    @GetMapping("/in-progress/marks")
    List<InProgressService.Mark> marks() {
        return service.marks();
    }

    @GetMapping("/in-progress")
    List<InProgressService.Card> board() {
        return service.board();
    }

    @PutMapping("/projects/{id}/in-progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void mark(@PathVariable long id, @RequestBody(required = false) MarkRequest body) {
        service.mark(id, body == null ? null : body.note());
    }

    @DeleteMapping("/projects/{id}/in-progress")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unmark(@PathVariable long id) {
        service.unmark(id);
    }
}
