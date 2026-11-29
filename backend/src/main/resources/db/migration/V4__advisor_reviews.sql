-- Claude-assisted reviews of a repository's fix plan. The dashboard computes the plan; Claude (local Claude Code
-- CLI, read-only tools, run inside the repository) inspects the code base and makes the final call per step.
CREATE TABLE advisor_review (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id      BIGINT       NOT NULL,
    scope           TEXT         NOT NULL,
    status          TEXT         NOT NULL DEFAULT 'QUEUED',
    model           TEXT,
    prompt          TEXT         NOT NULL,
    steps           JSONB        NOT NULL DEFAULT '[]'::jsonb,
    report_markdown TEXT,
    decisions       JSONB,
    cost_usd        NUMERIC(10, 4),
    duration_ms     BIGINT,
    num_turns       INTEGER,
    error           TEXT,
    requested_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    CONSTRAINT pk_advisor_review PRIMARY KEY (id),
    CONSTRAINT fk_advisor_review_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_advisor_review_scope CHECK (scope IN ('CURRENT_LINES', 'ALL')),
    CONSTRAINT ck_advisor_review_status CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX ix_advisor_review_project ON advisor_review (project_id, requested_at DESC);

COMMENT ON COLUMN advisor_review.steps IS 'The plan steps sent to Claude: [{step, groupId, action}] - maps Claude''s per-step decisions back to solutions';
COMMENT ON COLUMN advisor_review.decisions IS 'Claude''s structured verdict: {summary, overallRisk, steps:[{step, decision, targetVersion, reason, codeChanges, tests}], finalOrder, additionalSteps}';
