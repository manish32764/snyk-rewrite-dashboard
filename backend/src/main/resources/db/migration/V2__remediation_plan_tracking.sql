-- =====================================================================================
-- Tracked remediation plans: a saved schedule, the status of each item, and progress over time.
--   remediation_plan ──< remediation_plan_item
--   remediation_plan ──< remediation_plan_progress   (one point per reconciliation that changed something)
-- =====================================================================================
SET search_path TO dashboard;

CREATE TABLE remediation_plan (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY,
    name                TEXT        NOT NULL,
    project_ids         BIGINT[]    NOT NULL DEFAULT '{}',
    strategy            TEXT        NOT NULL,
    capacity            INTEGER     NOT NULL,
    include_code        BOOLEAN     NOT NULL,
    defer_breaking      BOOLEAN     NOT NULL,
    status              TEXT        NOT NULL DEFAULT 'ACTIVE',
    baseline_critical   INTEGER     NOT NULL,
    baseline_high       INTEGER     NOT NULL,
    baseline_medium     INTEGER     NOT NULL,
    baseline_low        INTEGER     NOT NULL,
    baseline_risk       INTEGER     NOT NULL,
    replaced_by_id      BIGINT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    archived_at         TIMESTAMPTZ,
    last_reconciled_at  TIMESTAMPTZ,
    row_version         INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT pk_remediation_plan PRIMARY KEY (id),
    CONSTRAINT fk_remediation_plan_replaced_by FOREIGN KEY (replaced_by_id) REFERENCES remediation_plan (id),
    CONSTRAINT ck_remediation_plan_status CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    CONSTRAINT ck_remediation_plan_strategy CHECK (strategy IN ('BALANCED', 'CRITICAL_FIRST', 'QUICK_WINS')),
    CONSTRAINT ck_remediation_plan_capacity CHECK (capacity BETWEEN 1 AND 2000),
    CONSTRAINT ck_remediation_plan_name CHECK (length(btrim(name)) > 0),
    CONSTRAINT ck_remediation_plan_archived CHECK ((status = 'ARCHIVED') = (archived_at IS NOT NULL))
);
CREATE INDEX ix_remediation_plan_status ON remediation_plan (status, created_at DESC);
CREATE INDEX ix_remediation_plan_replaced_by ON remediation_plan (replaced_by_id) WHERE replaced_by_id IS NOT NULL;
COMMENT ON COLUMN remediation_plan.project_ids IS 'Scope; empty array = whole portfolio.';

CREATE TABLE remediation_plan_item (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY,
    plan_id             BIGINT      NOT NULL,
    phase               INTEGER     NOT NULL,
    item_key            TEXT        NOT NULL,
    project_id          BIGINT      NOT NULL,
    kind                TEXT        NOT NULL,
    title               TEXT        NOT NULL,
    package_name        TEXT,
    from_version        TEXT,
    to_version          TEXT,
    critical_count      INTEGER     NOT NULL,
    high_count          INTEGER     NOT NULL,
    medium_count        INTEGER     NOT NULL,
    low_count           INTEGER     NOT NULL,
    cost                INTEGER     NOT NULL,
    verdict             TEXT,
    analysis_id         BIGINT,
    reasons             TEXT[]      NOT NULL DEFAULT '{}',
    status              TEXT        NOT NULL DEFAULT 'PLANNED',
    resolved_by_scan    BOOLEAN     NOT NULL DEFAULT FALSE,
    status_changed_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_remediation_plan_item PRIMARY KEY (id),
    CONSTRAINT uq_remediation_plan_item UNIQUE (plan_id, item_key),
    CONSTRAINT fk_remediation_plan_item_plan FOREIGN KEY (plan_id) REFERENCES remediation_plan (id) ON DELETE CASCADE,
    CONSTRAINT fk_remediation_plan_item_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_remediation_plan_item_analysis FOREIGN KEY (analysis_id) REFERENCES compatibility_analysis (id) ON DELETE SET NULL,
    CONSTRAINT ck_remediation_plan_item_kind CHECK (kind IN ('UPGRADE', 'CODE_FIX')),
    CONSTRAINT ck_remediation_plan_item_status CHECK (status IN ('PLANNED', 'IN_PROGRESS', 'DONE', 'SKIPPED')),
    CONSTRAINT ck_remediation_plan_item_phase CHECK (phase >= 1),
    CONSTRAINT ck_remediation_plan_item_cost CHECK (cost >= 1),
    CONSTRAINT ck_remediation_plan_item_counts CHECK (critical_count >= 0 AND high_count >= 0 AND medium_count >= 0 AND low_count >= 0),
    CONSTRAINT ck_remediation_plan_item_resolved CHECK (NOT resolved_by_scan OR status = 'DONE')
);
CREATE INDEX ix_remediation_plan_item_plan_phase ON remediation_plan_item (plan_id, phase);
CREATE INDEX ix_remediation_plan_item_project ON remediation_plan_item (project_id);
CREATE INDEX ix_remediation_plan_item_analysis ON remediation_plan_item (analysis_id) WHERE analysis_id IS NOT NULL;
COMMENT ON COLUMN remediation_plan_item.resolved_by_scan IS 'TRUE when a later scan showed the item''s vulnerabilities gone (not a manual tick).';

CREATE TABLE remediation_plan_progress (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    plan_id         BIGINT      NOT NULL,
    recorded_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    trigger         TEXT        NOT NULL,
    items_done      INTEGER     NOT NULL,
    items_total     INTEGER     NOT NULL,
    points_done     INTEGER     NOT NULL,
    points_total    INTEGER     NOT NULL,
    open_critical   INTEGER     NOT NULL,
    open_high       INTEGER     NOT NULL,
    open_medium     INTEGER     NOT NULL,
    open_low        INTEGER     NOT NULL,
    open_risk       INTEGER     NOT NULL,
    CONSTRAINT pk_remediation_plan_progress PRIMARY KEY (id),
    CONSTRAINT fk_remediation_plan_progress_plan FOREIGN KEY (plan_id) REFERENCES remediation_plan (id) ON DELETE CASCADE,
    CONSTRAINT ck_remediation_plan_progress_trigger CHECK (trigger IN ('CREATED', 'SCAN', 'MANUAL', 'REFRESH'))
);
CREATE INDEX ix_remediation_plan_progress_plan ON remediation_plan_progress (plan_id, recorded_at);
