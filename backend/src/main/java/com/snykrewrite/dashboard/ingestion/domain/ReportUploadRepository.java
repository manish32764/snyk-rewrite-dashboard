package com.snykrewrite.dashboard.ingestion.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReportUploadRepository extends JpaRepository<ReportUpload, Long> {

    Optional<ReportUpload> findBySha256(String sha256);

    List<ReportUpload> findTop100ByOrderByUploadedAtDesc();

    /** Recovery after a crash: work that was in flight can never finish. */
    @Modifying
    @Query("""
            update ReportUpload u set u.status = com.snykrewrite.dashboard.ingestion.domain.UploadStatus.FAILED,
                   u.errorMessage = 'Interrupted by a restart; upload the file again.', u.completedAt = :now
             where u.status in (com.snykrewrite.dashboard.ingestion.domain.UploadStatus.RECEIVED,
                                com.snykrewrite.dashboard.ingestion.domain.UploadStatus.PARSING)
            """)
    int failInterrupted(Instant now);
}
