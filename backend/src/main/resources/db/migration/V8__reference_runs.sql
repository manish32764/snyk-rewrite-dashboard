-- Portfolio reference apps: one twin app per Spring Boot target x web server, carrying the standard Boot-property
-- overrides of that line and the union of starters the repositories use. A passed run proves every repository step
-- whose overrides and starters it covers - no per-repository twin needed. "spec" is the exact snapshot tested.
CREATE TABLE reference_run (
    id            BIGINT GENERATED ALWAYS AS IDENTITY,
    ref_key       TEXT        NOT NULL,
    boot_version  TEXT        NOT NULL,
    container     TEXT        NOT NULL,
    spec          JSONB       NOT NULL,
    status        TEXT        NOT NULL DEFAULT 'QUEUED',
    verdict       TEXT,
    progress      TEXT,
    result        JSONB,
    log_tail      TEXT,
    error         TEXT,
    requested_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at    TIMESTAMPTZ,
    finished_at   TIMESTAMPTZ,
    CONSTRAINT pk_reference_run PRIMARY KEY (id),
    CONSTRAINT ck_reference_run_container CHECK (container IN ('tomcat', 'undertow', 'jetty')),
    CONSTRAINT ck_reference_run_status CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_reference_run_verdict CHECK (verdict IS NULL OR verdict IN ('PASSED', 'FAILED', 'INCONCLUSIVE'))
);

CREATE INDEX ix_reference_run_key ON reference_run (ref_key, requested_at DESC);
