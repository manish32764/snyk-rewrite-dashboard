package com.snykrewrite.dashboard.ingestion.api;

import com.snykrewrite.dashboard.ingestion.application.ReportIngestionService;
import com.snykrewrite.dashboard.ingestion.domain.ReportUpload;
import com.snykrewrite.dashboard.ingestion.parsing.ReportFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/uploads")
class ReportUploadController {

    private final ReportIngestionService ingestion;

    ReportUploadController(ReportIngestionService ingestion) {
        this.ingestion = ingestion;
    }

    /** 202 for a new file (processing continues in the background); 200 when the identical file was already uploaded. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadView> upload(@RequestPart("file") MultipartFile file,
                                      @RequestParam(value = "project", required = false) String project) throws IOException {
        var receipt = ingestion.submit(file.getOriginalFilename(), file.getContentType(), file.getBytes(), project);
        var view = UploadView.of(ingestion.get(receipt.uploadId()), receipt.duplicate());
        return ResponseEntity.status(receipt.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED).body(view);
    }

    @GetMapping
    List<UploadView> list() {
        return ingestion.recent().stream().map(u -> UploadView.of(u, false)).toList();
    }

    @GetMapping("/{id}")
    UploadView get(@PathVariable long id) {
        return UploadView.of(ingestion.get(id), false);
    }

    record UploadView(long id, String fileName, long sizeBytes, ReportFormat format, String status,
                      String projectHint, int findingsParsed, int projectsAffected, List<String> warnings,
                      String errorMessage, Instant uploadedAt, Instant completedAt, boolean duplicate) {

        static UploadView of(ReportUpload u, boolean duplicate) {
            return new UploadView(u.getId(), u.getOriginalFilename(), u.getSizeBytes(), u.getDetectedFormat(),
                    u.getStatus().name(), u.getProjectHint(), u.getFindingsParsed(), u.getProjectsAffected(),
                    u.getWarnings(), u.getErrorMessage(), u.getUploadedAt(), u.getCompletedAt(), duplicate);
        }
    }
}
