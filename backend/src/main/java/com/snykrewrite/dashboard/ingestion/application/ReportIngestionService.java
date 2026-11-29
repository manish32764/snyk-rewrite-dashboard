package com.snykrewrite.dashboard.ingestion.application;

import com.snykrewrite.dashboard.findings.domain.IssueType;
import com.snykrewrite.dashboard.findings.domain.SnapshotCommand;
import com.snykrewrite.dashboard.findings.domain.SnapshotOutcome;
import com.snykrewrite.dashboard.findings.domain.SnapshotWriter;
import com.snykrewrite.dashboard.ingestion.domain.ReportContentStore;
import com.snykrewrite.dashboard.ingestion.domain.ReportUpload;
import com.snykrewrite.dashboard.ingestion.domain.ReportUploadRepository;
import com.snykrewrite.dashboard.ingestion.domain.UploadStatus;
import com.snykrewrite.dashboard.ingestion.parsing.ExplicitRecommendation;
import com.snykrewrite.dashboard.ingestion.parsing.NormalizedFinding;
import com.snykrewrite.dashboard.ingestion.parsing.ParsedReport;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParser;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParserRegistry;
import com.snykrewrite.dashboard.ingestion.parsing.ReportParsingException;
import com.snykrewrite.dashboard.ingestion.parsing.ReportSource;
import com.snykrewrite.dashboard.project.application.ProjectService;
import com.snykrewrite.dashboard.project.domain.BuildTool;
import com.snykrewrite.dashboard.project.domain.Project;
import com.snykrewrite.dashboard.project.domain.ProjectSlug;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import com.snykrewrite.dashboard.upgrade.domain.UpgradeRecommendationPlanner;
import com.snykrewrite.dashboard.upgrade.infrastructure.RecommendationStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Use case: "a user uploads a report". Accepting is synchronous and idempotent (content-hash dedupe);
 * parsing and reconciliation run asynchronously, one transaction per project so a bad row for one
 * repository never discards the others.
 */
@Service
public class ReportIngestionService {

    private static final Logger log = LoggerFactory.getLogger(ReportIngestionService.class);

    private final ReportUploadRepository uploads;
    private final ReportContentStore contents;
    private final ReportParserRegistry parsers;
    private final ProjectService projects;
    private final SnapshotWriter snapshots;
    private final UpgradeRecommendationPlanner planner;
    private final RecommendationStore recommendations;
    private final TransactionTemplate tx;
    private final TaskExecutor executor;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public ReportIngestionService(ReportUploadRepository uploads, ReportContentStore contents,
                                  ReportParserRegistry parsers, ProjectService projects, SnapshotWriter snapshots,
                                  UpgradeRecommendationPlanner planner, RecommendationStore recommendations,
                                  TransactionTemplate tx, @Qualifier("ingestionExecutor") TaskExecutor executor,
                                  Clock clock, ApplicationEventPublisher events) {
        this.uploads = uploads;
        this.contents = contents;
        this.parsers = parsers;
        this.projects = projects;
        this.snapshots = snapshots;
        this.planner = planner;
        this.recommendations = recommendations;
        this.tx = tx;
        this.executor = executor;
        this.clock = clock;
        this.events = events;
    }

    public record UploadReceipt(long uploadId, boolean duplicate) {
    }

    public UploadReceipt submit(String fileName, String contentType, byte[] content, String projectHint) {
        if (content.length == 0) {
            throw new IllegalArgumentException("The uploaded file is empty.");
        }
        String sha256 = sha256(content, projectHint);
        var existing = uploads.findBySha256(sha256);
        if (existing.isPresent()) {
            if (existing.get().getStatus() != UploadStatus.FAILED) {
                return new UploadReceipt(existing.get().getId(), true);
            }
            long retryId = existing.get().getId();
            tx.executeWithoutResult(s -> get(retryId).retry());
            executor.execute(() -> process(retryId));
            return new UploadReceipt(retryId, false);
        }
        long id = tx.execute(status -> {
            ReportUpload upload = uploads.save(ReportUpload.receive(fileName, contentType, content.length, sha256,
                    projectHint, clock.instant()));
            contents.save(upload.getId(), content);
            return upload.getId();
        });
        executor.execute(() -> process(id));
        return new UploadReceipt(id, false);
    }

    public ReportUpload get(long id) {
        return uploads.findById(id).orElseThrow(() -> new ResourceNotFoundException("Upload", id));
    }

    public List<ReportUpload> recent() {
        return uploads.findTop100ByOrderByUploadedAtDesc();
    }

    @EventListener(ApplicationReadyEvent.class)
    void recoverInterruptedUploads() {
        Integer failed = tx.execute(s -> uploads.failInterrupted(clock.instant()));
        if (failed != null && failed > 0) {
            log.warn("Marked {} interrupted uploads as failed", failed);
        }
    }

    void process(long uploadId) {
        try {
            ReportUpload upload = tx.execute(s -> {
                ReportUpload u = get(uploadId);
                u.startParsing();
                return u;
            });
            byte[] content = contents.load(uploadId).orElseThrow(() -> new ResourceNotFoundException("Upload content", uploadId));
            ReportSource source = new ReportSource(upload.getOriginalFilename(), upload.getContentType(), content,
                    upload.getProjectHint());
            ReportParser parser = parsers.parserFor(source);
            tx.executeWithoutResult(s -> get(uploadId).recognisedAs(parser.format()));

            ParsedReport report = parser.parse(source);
            Instant scannedAt = report.reportedAt() != null ? report.reportedAt() : upload.getUploadedAt();
            List<String> warnings = new ArrayList<>(report.warnings());
            int projectCount = reconcileProjects(uploadId, report, scannedAt, warnings);

            tx.executeWithoutResult(s -> get(uploadId).complete(report.findings().size(), projectCount, warnings,
                    clock.instant()));
            if (projectCount > 0) {
                events.publishEvent(new ReportIngestedEvent(uploadId, projectCount, report.findings().size()));
            }
            log.info("Upload {} ({}) processed: {} findings across {} projects", uploadId, parser.format(),
                    report.findings().size(), projectCount);
        } catch (ReportParsingException e) {
            markFailed(uploadId, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Upload {} failed", uploadId, e);
            markFailed(uploadId, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private int reconcileProjects(long uploadId, ParsedReport report, Instant scannedAt, List<String> warnings) {
        Map<ProjectSlug, List<NormalizedFinding>> findingsByProject = report.findings().stream()
                .collect(Collectors.groupingBy(f -> ProjectSlug.of(f.projectKey()), LinkedHashMap::new, Collectors.toList()));
        Map<ProjectSlug, List<ExplicitRecommendation>> plansByProject = report.recommendations().stream()
                .collect(Collectors.groupingBy(r -> ProjectSlug.of(r.projectKey())));
        Map<ProjectSlug, Set<IssueType>> scopes = report.scopes().entrySet().stream()
                .collect(Collectors.toMap(e -> ProjectSlug.of(e.getKey()), Map.Entry::getValue, (a, b) -> a));
        Map<ProjectSlug, String> buildTools = report.buildTools().entrySet().stream()
                .collect(Collectors.toMap(e -> ProjectSlug.of(e.getKey()), Map.Entry::getValue, (a, b) -> a));

        int processed = 0;
        for (Map.Entry<ProjectSlug, Set<IssueType>> scope : scopes.entrySet()) {
            ProjectSlug slug = scope.getKey();
            try {
                Project project = projects.findOrRegister(slug, BuildTool.parse(buildTools.get(slug)));
                List<NormalizedFinding> findings = findingsByProject.getOrDefault(slug, List.of());
                List<ExplicitRecommendation> plan = plansByProject.getOrDefault(slug, List.of());
                tx.executeWithoutResult(s -> {
                    SnapshotOutcome outcome = snapshots.record(new SnapshotCommand(project.getId(), uploadId,
                            scannedAt, scope.getValue(), findings));
                    recommendations.save(project.getId(), outcome.snapshotId(), planner.plan(findings, plan));
                });
                processed++;
            } catch (RuntimeException e) {
                log.warn("Upload {}: project {} could not be recorded", uploadId, slug, e);
                warnings.add("Project %s was skipped: %s".formatted(slug, e.getMessage()));
            }
        }
        return processed;
    }

    private void markFailed(long uploadId, String reason) {
        tx.executeWithoutResult(s -> uploads.findById(uploadId).ifPresent(u -> u.fail(reason, clock.instant())));
    }

    /** The project hint is part of the identity: the same file attributed to two projects is two uploads. */
    private static String sha256(byte[] content, String projectHint) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(content);
            if (projectHint != null && !projectHint.isBlank()) {
                digest.update(projectHint.trim().getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
