package com.snykrewrite.dashboard.export;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
class ExportController {

    private final UpgradeWorkbookService workbooks;

    ExportController(UpgradeWorkbookService workbooks) {
        this.workbooks = workbooks;
    }

    /**
     * One repository's upgrade as an Excel workbook. Without parameters it uses the repository's saved Java and Spring
     * Boot decisions (as the planner does); {@code skip} leaves out unticked changes (group ids, comma-separated).
     */
    @GetMapping("/projects/{id}/upgrade.xlsx")
    ResponseEntity<byte[]> upgrade(@PathVariable long id, @RequestParam(required = false) Integer java,
                                   @RequestParam(required = false) String boot, @RequestParam(required = false) String skip) throws IOException {
        Set<String> skipped = skip == null || skip.isBlank() ? Set.of()
                : Arrays.stream(skip.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        UpgradeWorkbookService.Export x = workbooks.export(id, java, boot == null || boot.isBlank() ? null : boot, skipped);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + x.fileName() + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(x.bytes());
    }
}
