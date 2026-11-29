package com.snykrewrite.dashboard.catalog;

import com.snykrewrite.dashboard.shared.domain.Severity;

import java.util.List;

public record AdvisoryDraft(
        String externalId,
        String title,
        Severity severity,
        Double cvssScore,
        List<String> cveIds,
        List<String> cweIds,
        String referenceUrl) {
}
