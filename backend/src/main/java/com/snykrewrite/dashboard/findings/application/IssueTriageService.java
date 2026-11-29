package com.snykrewrite.dashboard.findings.application;

import com.snykrewrite.dashboard.shared.error.DomainRuleViolationException;
import com.snykrewrite.dashboard.shared.error.ResourceNotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** User decisions on an issue. IGNORED survives re-scans; un-ignoring returns the issue to OPEN. */
@Service
public class IssueTriageService {

    private final JdbcClient jdbc;

    public IssueTriageService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void ignore(long issueId) {
        int updated = jdbc.sql("""
                        UPDATE issue SET status = 'IGNORED', resolved_at = NULL, row_version = row_version + 1
                        WHERE id = ? AND status = 'OPEN'
                        """).param(issueId).update();
        requireTransition(issueId, updated, "Only open issues can be ignored");
    }

    @Transactional
    public void unignore(long issueId) {
        int updated = jdbc.sql("""
                        UPDATE issue SET status = 'OPEN', row_version = row_version + 1
                        WHERE id = ? AND status = 'IGNORED'
                        """).param(issueId).update();
        requireTransition(issueId, updated, "Only ignored issues can be restored");
    }

    private void requireTransition(long issueId, int updated, String rule) {
        if (updated == 1) {
            return;
        }
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM issue WHERE id = ?)").param(issueId)
                .query(Boolean.class).single();
        if (!exists) {
            throw new ResourceNotFoundException("Issue", issueId);
        }
        throw new DomainRuleViolationException(rule);
    }
}
