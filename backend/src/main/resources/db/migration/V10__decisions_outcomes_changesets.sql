-- Step 2 of the planner (Spring Boot target) is saved like the Java target, so decisions are shared and reused.
ALTER TABLE project ADD COLUMN target_boot_version text;

-- What actually happened when a team applied an upgrade step or a jar version in a repository.
-- Automatic evidence (binary checks, sandbox builds) is read live from compatibility_analysis and
-- verification_run; this table holds what people report ("worked in prod", "broke at startup").
CREATE TABLE upgrade_outcome (
    id            bigint GENERATED ALWAYS AS IDENTITY,
    project_id    bigint      NOT NULL,
    step_action   text        NOT NULL,
    package_name  text,
    to_version    text,
    boot_version  text,
    java_release  smallint,
    outcome       text        NOT NULL,
    detail        text,
    recorded_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_upgrade_outcome PRIMARY KEY (id),
    CONSTRAINT fk_upgrade_outcome_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_upgrade_outcome_outcome CHECK (outcome IN ('WORKS', 'BREAKS'))
);
CREATE INDEX ix_upgrade_outcome_action ON upgrade_outcome (step_action);
CREATE INDEX ix_upgrade_outcome_package ON upgrade_outcome (package_name, to_version);

-- Code changes written by Claude on a disposable copy (replaces OpenRewrite recipes): the patch, and whether it compiles.
CREATE TABLE change_set (
    id            bigint GENERATED ALWAYS AS IDENTITY,
    project_id    bigint      NOT NULL,
    kind          text        NOT NULL,
    title         text        NOT NULL,
    request       jsonb       NOT NULL DEFAULT '{}'::jsonb,
    status        text        NOT NULL DEFAULT 'QUEUED',
    verdict       text,
    progress      text,
    patch         text,
    result        jsonb,
    log_tail      text,
    error         text,
    cost_usd      numeric(10, 4),
    requested_at  timestamptz NOT NULL DEFAULT now(),
    started_at    timestamptz,
    finished_at   timestamptz,
    CONSTRAINT pk_change_set PRIMARY KEY (id),
    CONSTRAINT fk_change_set_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_change_set_kind CHECK (kind IN ('UPGRADE', 'CODE_FIX')),
    CONSTRAINT ck_change_set_status CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_change_set_verdict CHECK (verdict IS NULL OR verdict IN ('COMPILES', 'DOES_NOT_COMPILE', 'NOT_BUILT', 'NO_CHANGE'))
);
CREATE INDEX ix_change_set_project ON change_set (project_id, requested_at DESC);
