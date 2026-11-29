-- Proving a fix-plan step beyond static analysis:
--   TWIN_APP     a generated Spring Boot app with the repository's library combination and settings (designed by
--                Claude from the repository, code fixed by the dashboard) is built, started and probed with requests;
--   REPO_BUILD   a disposable copy of the repository gets the step applied (by Claude, inside the copy only) and is
--                built with tests; on failure the unchanged copy is built too, to separate pre-existing breakage.
CREATE TABLE verification_run (
    id            BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id    BIGINT      NOT NULL,
    group_id      TEXT        NOT NULL,
    step_action   TEXT        NOT NULL,
    kind          TEXT        NOT NULL,
    status        TEXT        NOT NULL DEFAULT 'QUEUED',
    verdict       TEXT,
    progress      TEXT,
    result        JSONB,
    log_tail      TEXT,
    error         TEXT,
    cost_usd      NUMERIC(10, 4),
    requested_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT pk_verification_run PRIMARY KEY (id),
    CONSTRAINT fk_verification_run_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_verification_run_kind CHECK (kind IN ('TWIN_APP', 'REPO_BUILD')),
    CONSTRAINT ck_verification_run_status CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_verification_run_verdict CHECK (verdict IS NULL OR verdict IN ('PASSED', 'FAILED', 'INCONCLUSIVE'))
);

CREATE INDEX ix_verification_run_project ON verification_run (project_id, requested_at DESC);
