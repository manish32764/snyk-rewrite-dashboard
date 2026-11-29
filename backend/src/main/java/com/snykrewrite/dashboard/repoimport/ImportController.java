package com.snykrewrite.dashboard.repoimport;

import com.snykrewrite.dashboard.transfer.DataTransferService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api")
class ImportController {

    private final RepoImportService imports;
    private final DataTransferService transfer;

    ImportController(RepoImportService imports, DataTransferService transfer) {
        this.imports = imports;
        this.transfer = transfer;
    }

    record FolderRequest(String folder) {
    }

    /** The token is used for this clone only: it is not stored or logged. */
    record UrlRequest(List<String> urls, String token) {
    }

    @GetMapping("/imports")
    List<RepoImportService.Job> list() {
        return imports.list();
    }

    @GetMapping("/imports/tooling")
    RepoImportService.Tooling tooling() {
        return imports.tooling();
    }

    @PostMapping("/imports/folder")
    List<RepoImportService.Job> folder(@RequestBody FolderRequest body) {
        return imports.fromFolder(body.folder());
    }

    @PostMapping("/imports/urls")
    List<RepoImportService.Job> urls(@RequestBody UrlRequest body) {
        return imports.fromUrls(body.urls(), body.token());
    }

    @PostMapping(value = "/imports/sheet", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    List<RepoImportService.Job> sheet(@RequestParam("file") MultipartFile file, @RequestParam(value = "token", required = false) String token) throws Exception {
        return imports.fromSheet(file.getOriginalFilename(), file.getBytes(), token);
    }

    @PostMapping("/imports/{id}/retry")
    RepoImportService.Job retry(@PathVariable long id) {
        return imports.retry(id);
    }

    /** The whole analysis as one zip of CSV files, to load on another machine. */
    @GetMapping("/data/export")
    void export(HttpServletResponse response) throws Exception {
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", "attachment; filename=\"snyk-dashboard-data-" + LocalDate.now() + ".zip\"");
        transfer.export(response.getOutputStream());
    }

    /** Replaces all data with the zip's contents (all or nothing). */
    @PostMapping(value = "/data/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    DataTransferService.Summary load(@RequestParam("file") MultipartFile file) throws Exception {
        Path tmp = Files.createTempFile("dashboard-import-", ".zip");
        try {
            file.transferTo(tmp);
            return transfer.load(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
