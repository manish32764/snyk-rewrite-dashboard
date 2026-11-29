-- Vulnerabilities of one jar version as Snyk's public vulnerability database lists them (security.snyk.io),
-- fetched on request ("Fetch from Snyk") and kept, so versions can be compared without fetching again.
CREATE TABLE snyk_version_vulns (
    coordinate  text        NOT NULL,
    version     text        NOT NULL,
    status      text        NOT NULL,
    vulns       jsonb       NOT NULL DEFAULT '[]'::jsonb,
    error       text,
    fetched_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_snyk_version_vulns PRIMARY KEY (coordinate, version),
    CONSTRAINT ck_snyk_version_vulns_status CHECK (status IN ('OK', 'NOT_FOUND', 'FAILED'))
);

-- Maven's dependency:analyze per repository: declared dependencies the compiled code never uses (and the reverse).
CREATE TABLE dependency_analysis (
    project_id   bigint      NOT NULL,
    status       text        NOT NULL,
    error        text,
    modules      integer     NOT NULL DEFAULT 0,
    started_at   timestamptz NOT NULL DEFAULT now(),
    finished_at  timestamptz,
    CONSTRAINT pk_dependency_analysis PRIMARY KEY (project_id),
    CONSTRAINT fk_dependency_analysis_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_dependency_analysis_status CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'UNSUPPORTED'))
);

CREATE TABLE dependency_finding (
    id           bigint GENERATED ALWAYS AS IDENTITY,
    project_id   bigint NOT NULL,
    module       text   NOT NULL,
    coordinate   text   NOT NULL,
    version      text,
    scope        text,
    finding      text   NOT NULL,
    category     text   NOT NULL,
    verdict      text   NOT NULL,
    reason       text   NOT NULL,
    proof_status text,
    proof        jsonb,
    CONSTRAINT pk_dependency_finding PRIMARY KEY (id),
    CONSTRAINT fk_dependency_finding_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_dependency_finding_finding CHECK (finding IN ('UNUSED_DECLARED', 'USED_UNDECLARED'))
);
CREATE INDEX ix_dependency_finding_project ON dependency_finding (project_id);
