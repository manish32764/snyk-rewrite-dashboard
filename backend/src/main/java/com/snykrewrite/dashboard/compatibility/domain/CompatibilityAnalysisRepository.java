package com.snykrewrite.dashboard.compatibility.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CompatibilityAnalysisRepository extends JpaRepository<CompatibilityAnalysis, Long> {

    Optional<CompatibilityAnalysis> findFirstByProjectIdAndPackageIdAndFromVersionAndToVersionOrderByRequestedAtDesc(
            long projectId, long packageId, String fromVersion, String toVersion);

    List<CompatibilityAnalysis> findTop200ByProjectIdOrderByRequestedAtDesc(long projectId);

    List<CompatibilityAnalysis> findByStatusOrderByRequestedAtAsc(AnalysisStatus status);

    @Modifying
    @Query("""
            update CompatibilityAnalysis a set a.status = com.snykrewrite.dashboard.compatibility.domain.AnalysisStatus.FAILED,
                   a.errorMessage = 'Interrupted by a restart; run the analysis again.', a.completedAt = :now
             where a.status = com.snykrewrite.dashboard.compatibility.domain.AnalysisStatus.RUNNING
            """)
    int failInterrupted(Instant now);
}
