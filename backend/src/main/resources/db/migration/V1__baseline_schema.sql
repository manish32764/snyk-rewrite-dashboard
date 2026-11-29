-- =====================================================================================
-- Snyk Rewrite Dashboard - baseline schema
--
-- Conventions
--   * Every table lives in schema "dashboard"; snake_case; singular table names.
--   * Surrogate keys are BIGINT identity; natural keys are protected by UNIQUE constraints.
--   * Closed vocabularies are TEXT + CHECK (cheaper to evolve than native ENUM types).
--   * All instants are TIMESTAMPTZ. Mutable aggregates carry "row_version" for optimistic locking.
--   * Every foreign key has a supporting index. Constraint names are explicit (pk_/fk_/uq_/ck_/ix_).
--   * Raw uploaded bytes are kept apart from upload metadata so list queries never touch TOAST.
--
-- Model
--   project ──< scan_snapshot >── report_upload ──1 report_upload_content
--   project ──< issue ──< issue_observation >── scan_snapshot
--   issue >── advisory, issue >── software_package
--   scan_snapshot ──< upgrade_recommendation >── software_package
--   software_package ──< version_risk_profile            (vulnerability-intelligence cache)
--   project ──< compatibility_analysis ──< compatibility_finding
-- =====================================================================================

CREATE SCHEMA IF NOT EXISTS dashboard;
SET search_path TO dashboard;

-- -------------------------------------------------------------------------------------
-- project: one source repository (e.g. "1024-lab/smart-admin")
-- -------------------------------------------------------------------------------------
CREATE TABLE project (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    slug            TEXT        NOT NULL,
    display_name    TEXT        NOT NULL,
    source_url      TEXT,
    build_tool      TEXT        NOT NULL DEFAULT 'UNKNOWN',
    java_release    SMALLINT,
    local_path      TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version     INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT pk_project PRIMARY KEY (id),
    CONSTRAINT uq_project_slug UNIQUE (slug),
    CONSTRAINT ck_project_build_tool CHECK (build_tool IN ('MAVEN', 'GRADLE', 'UNKNOWN')),
    CONSTRAINT ck_project_java_release CHECK (java_release IS NULL OR java_release BETWEEN 1 AND 99),
    CONSTRAINT ck_project_slug_not_blank CHECK (length(btrim(slug)) > 0)
);
COMMENT ON TABLE project IS 'A scanned source repository. slug is the stable natural key (owner/name).';

-- -------------------------------------------------------------------------------------
-- report_upload: a file a user uploaded (any supported format)
-- -------------------------------------------------------------------------------------
CREATE TABLE report_upload (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY,
    original_filename   TEXT        NOT NULL,
    content_type        TEXT,
    size_bytes          BIGINT      NOT NULL,
    sha256              CHAR(64)    NOT NULL,
    detected_format     TEXT,
    status              TEXT        NOT NULL DEFAULT 'RECEIVED',
    project_hint        TEXT,
    findings_parsed     INTEGER     NOT NULL DEFAULT 0,
    projects_affected   INTEGER     NOT NULL DEFAULT 0,
    warnings            TEXT[]      NOT NULL DEFAULT '{}',
    error_message       TEXT,
    uploaded_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at        TIMESTAMPTZ,
    row_version         INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT pk_report_upload PRIMARY KEY (id),
    CONSTRAINT uq_report_upload_sha256 UNIQUE (sha256),
    CONSTRAINT ck_report_upload_status CHECK (status IN ('RECEIVED', 'PARSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_report_upload_format CHECK (detected_format IS NULL OR detected_format IN
        ('EXCEL', 'CSV', 'SNYK_CLI_JSON', 'SARIF')),
    CONSTRAINT ck_report_upload_size CHECK (size_bytes >= 0),
    CONSTRAINT ck_report_upload_counts CHECK (findings_parsed >= 0 AND projects_affected >= 0)
);
CREATE INDEX ix_report_upload_uploaded_at ON report_upload (uploaded_at DESC);
COMMENT ON COLUMN report_upload.sha256 IS 'Content hash: makes re-uploading the same file idempotent.';

CREATE TABLE report_upload_content (
    report_upload_id    BIGINT NOT NULL,
    payload             BYTEA  NOT NULL,
    CONSTRAINT pk_report_upload_content PRIMARY KEY (report_upload_id),
    CONSTRAINT fk_report_upload_content_upload FOREIGN KEY (report_upload_id)
        REFERENCES report_upload (id) ON DELETE CASCADE
);
COMMENT ON TABLE report_upload_content IS 'Original bytes, retained so a report can be re-parsed after parser upgrades.';

-- -------------------------------------------------------------------------------------
-- scan_snapshot: the state of one project as described by one upload
-- -------------------------------------------------------------------------------------
CREATE TABLE scan_snapshot (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id          BIGINT      NOT NULL,
    report_upload_id    BIGINT      NOT NULL,
    scanned_at          TIMESTAMPTZ NOT NULL,
    covers_dependencies BOOLEAN     NOT NULL,
    covers_code         BOOLEAN     NOT NULL,
    critical_count      INTEGER     NOT NULL DEFAULT 0,
    high_count          INTEGER     NOT NULL DEFAULT 0,
    medium_count        INTEGER     NOT NULL DEFAULT 0,
    low_count           INTEGER     NOT NULL DEFAULT 0,
    resolved_count      INTEGER     NOT NULL DEFAULT 0,
    reopened_count      INTEGER     NOT NULL DEFAULT 0,
    new_count           INTEGER     NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_scan_snapshot PRIMARY KEY (id),
    CONSTRAINT uq_scan_snapshot_project_upload UNIQUE (project_id, report_upload_id),
    CONSTRAINT fk_scan_snapshot_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_scan_snapshot_upload FOREIGN KEY (report_upload_id) REFERENCES report_upload (id) ON DELETE CASCADE,
    CONSTRAINT ck_scan_snapshot_counts CHECK (critical_count >= 0 AND high_count >= 0 AND medium_count >= 0
        AND low_count >= 0 AND resolved_count >= 0 AND reopened_count >= 0 AND new_count >= 0),
    CONSTRAINT ck_scan_snapshot_scope CHECK (covers_dependencies OR covers_code)
);
CREATE INDEX ix_scan_snapshot_project_scanned ON scan_snapshot (project_id, scanned_at DESC);
CREATE INDEX ix_scan_snapshot_upload ON scan_snapshot (report_upload_id);
COMMENT ON COLUMN scan_snapshot.critical_count IS 'Denormalised roll-up of the observations in this snapshot (trend charts read it directly).';

-- -------------------------------------------------------------------------------------
-- software_package: ecosystem-qualified package identity (purl without version)
-- -------------------------------------------------------------------------------------
CREATE TABLE software_package (
    id          BIGINT GENERATED ALWAYS AS IDENTITY,
    ecosystem   TEXT        NOT NULL DEFAULT 'maven',
    namespace   TEXT        NOT NULL,
    name        TEXT        NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_software_package PRIMARY KEY (id),
    CONSTRAINT uq_software_package_identity UNIQUE (ecosystem, namespace, name),
    CONSTRAINT ck_software_package_ecosystem CHECK (ecosystem IN ('maven', 'npm', 'pypi', 'nuget', 'golang', 'generic'))
);
COMMENT ON TABLE software_package IS 'Maven groupId -> namespace, artifactId -> name. purl = pkg:<ecosystem>/<namespace>/<name>@<version>.';

-- -------------------------------------------------------------------------------------
-- advisory: deduplicated vulnerability catalogue (Snyk id / CVE)
-- -------------------------------------------------------------------------------------
CREATE TABLE advisory (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    external_id     TEXT          NOT NULL,
    title           TEXT          NOT NULL,
    severity        TEXT          NOT NULL,
    cvss_score      NUMERIC(3, 1),
    cve_ids         TEXT[]        NOT NULL DEFAULT '{}',
    cwe_ids         TEXT[]        NOT NULL DEFAULT '{}',
    reference_url   TEXT,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_advisory PRIMARY KEY (id),
    CONSTRAINT uq_advisory_external_id UNIQUE (external_id),
    CONSTRAINT ck_advisory_severity CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_advisory_cvss CHECK (cvss_score IS NULL OR cvss_score BETWEEN 0 AND 10)
);
CREATE INDEX ix_advisory_cve_ids ON advisory USING GIN (cve_ids);

-- -------------------------------------------------------------------------------------
-- issue: a finding tracked across snapshots (the unit whose lifecycle we report on)
-- -------------------------------------------------------------------------------------
CREATE TABLE issue (
    id                      BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id              BIGINT      NOT NULL,
    issue_type              TEXT        NOT NULL,
    fingerprint             CHAR(64)    NOT NULL,
    module                  TEXT        NOT NULL DEFAULT '(root)',
    severity                TEXT        NOT NULL,
    title                   TEXT        NOT NULL,
    advisory_id             BIGINT,
    package_id              BIGINT,
    rule_id                 TEXT,
    file_path               TEXT,
    line_number             INTEGER,
    status                  TEXT        NOT NULL DEFAULT 'OPEN',
    first_seen_snapshot_id  BIGINT      NOT NULL,
    last_seen_snapshot_id   BIGINT      NOT NULL,
    first_seen_at           TIMESTAMPTZ NOT NULL,
    last_seen_at            TIMESTAMPTZ NOT NULL,
    resolved_at             TIMESTAMPTZ,
    row_version             INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT pk_issue PRIMARY KEY (id),
    CONSTRAINT uq_issue_project_fingerprint UNIQUE (project_id, fingerprint),
    CONSTRAINT fk_issue_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_advisory FOREIGN KEY (advisory_id) REFERENCES advisory (id),
    CONSTRAINT fk_issue_package FOREIGN KEY (package_id) REFERENCES software_package (id),
    CONSTRAINT fk_issue_first_snapshot FOREIGN KEY (first_seen_snapshot_id) REFERENCES scan_snapshot (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_last_snapshot FOREIGN KEY (last_seen_snapshot_id) REFERENCES scan_snapshot (id) ON DELETE CASCADE,
    CONSTRAINT ck_issue_type CHECK (issue_type IN ('DEPENDENCY', 'CODE')),
    CONSTRAINT ck_issue_severity CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_issue_status CHECK (status IN ('OPEN', 'RESOLVED', 'IGNORED')),
    CONSTRAINT ck_issue_dependency_has_package CHECK (issue_type <> 'DEPENDENCY' OR package_id IS NOT NULL),
    CONSTRAINT ck_issue_resolved_at CHECK ((status = 'RESOLVED') = (resolved_at IS NOT NULL)),
    CONSTRAINT ck_issue_line CHECK (line_number IS NULL OR line_number > 0)
);
CREATE INDEX ix_issue_project_status ON issue (project_id, status);
CREATE INDEX ix_issue_open_severity ON issue (severity) WHERE status = 'OPEN';
CREATE INDEX ix_issue_package ON issue (package_id) WHERE package_id IS NOT NULL;
CREATE INDEX ix_issue_advisory ON issue (advisory_id) WHERE advisory_id IS NOT NULL;
CREATE INDEX ix_issue_first_snapshot ON issue (first_seen_snapshot_id);
CREATE INDEX ix_issue_last_snapshot ON issue (last_seen_snapshot_id);
COMMENT ON COLUMN issue.fingerprint IS 'sha256 of the version-independent identity, so an issue keeps its id when a version moves but the flaw remains.';

-- -------------------------------------------------------------------------------------
-- issue_observation: what a given snapshot said about an issue (fact table)
-- -------------------------------------------------------------------------------------
CREATE TABLE issue_observation (
    snapshot_id         BIGINT  NOT NULL,
    issue_id            BIGINT  NOT NULL,
    installed_version   TEXT,
    recommended_version TEXT,
    fixed_versions      TEXT[]  NOT NULL DEFAULT '{}',
    is_direct           BOOLEAN,
    introduced_through  TEXT,
    upgrade_path        TEXT,
    CONSTRAINT pk_issue_observation PRIMARY KEY (snapshot_id, issue_id),
    CONSTRAINT fk_issue_observation_snapshot FOREIGN KEY (snapshot_id) REFERENCES scan_snapshot (id) ON DELETE CASCADE,
    CONSTRAINT fk_issue_observation_issue FOREIGN KEY (issue_id) REFERENCES issue (id) ON DELETE CASCADE
);
CREATE INDEX ix_issue_observation_issue ON issue_observation (issue_id);

-- -------------------------------------------------------------------------------------
-- upgrade_recommendation: one row per vulnerable package version per module per snapshot
-- -------------------------------------------------------------------------------------
CREATE TABLE upgrade_recommendation (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY,
    snapshot_id         BIGINT  NOT NULL,
    project_id          BIGINT  NOT NULL,
    module              TEXT    NOT NULL DEFAULT '(root)',
    package_id          BIGINT  NOT NULL,
    current_version     TEXT    NOT NULL,
    target_version      TEXT,
    is_direct           BOOLEAN,
    introduced_through  TEXT,
    issue_count         INTEGER NOT NULL DEFAULT 0,
    critical_count      INTEGER NOT NULL DEFAULT 0,
    high_count          INTEGER NOT NULL DEFAULT 0,
    medium_count        INTEGER NOT NULL DEFAULT 0,
    low_count           INTEGER NOT NULL DEFAULT 0,
    major_version_jump  BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT pk_upgrade_recommendation PRIMARY KEY (id),
    CONSTRAINT uq_upgrade_recommendation UNIQUE (snapshot_id, module, package_id, current_version),
    CONSTRAINT fk_upgrade_recommendation_snapshot FOREIGN KEY (snapshot_id) REFERENCES scan_snapshot (id) ON DELETE CASCADE,
    CONSTRAINT fk_upgrade_recommendation_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_upgrade_recommendation_package FOREIGN KEY (package_id) REFERENCES software_package (id),
    CONSTRAINT ck_upgrade_recommendation_counts CHECK (issue_count >= 0 AND critical_count >= 0
        AND high_count >= 0 AND medium_count >= 0 AND low_count >= 0)
);
CREATE INDEX ix_upgrade_recommendation_project ON upgrade_recommendation (project_id);
CREATE INDEX ix_upgrade_recommendation_package ON upgrade_recommendation (package_id);

-- -------------------------------------------------------------------------------------
-- version_risk_profile: cached vulnerability counts for package@version from a source
-- -------------------------------------------------------------------------------------
CREATE TABLE version_risk_profile (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    package_id      BIGINT      NOT NULL,
    version         TEXT        NOT NULL,
    source          TEXT        NOT NULL,
    critical_count  INTEGER     NOT NULL DEFAULT 0,
    high_count      INTEGER     NOT NULL DEFAULT 0,
    medium_count    INTEGER     NOT NULL DEFAULT 0,
    low_count       INTEGER     NOT NULL DEFAULT 0,
    advisory_ids    TEXT[]      NOT NULL DEFAULT '{}',
    fetched_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_version_risk_profile PRIMARY KEY (id),
    CONSTRAINT uq_version_risk_profile UNIQUE (package_id, version, source),
    CONSTRAINT fk_version_risk_profile_package FOREIGN KEY (package_id) REFERENCES software_package (id) ON DELETE CASCADE,
    CONSTRAINT ck_version_risk_profile_source CHECK (source IN ('SNYK', 'OSV', 'UPLOADED_REPORTS')),
    CONSTRAINT ck_version_risk_profile_counts CHECK (critical_count >= 0 AND high_count >= 0
        AND medium_count >= 0 AND low_count >= 0),
    CONSTRAINT ck_version_risk_profile_expiry CHECK (expires_at > fetched_at)
);

-- -------------------------------------------------------------------------------------
-- compatibility_analysis: a jdeps/javap/source introspection run for one upgrade
-- -------------------------------------------------------------------------------------
CREATE TABLE compatibility_analysis (
    id                          BIGINT GENERATED ALWAYS AS IDENTITY,
    project_id                  BIGINT      NOT NULL,
    package_id                  BIGINT      NOT NULL,
    from_version                TEXT        NOT NULL,
    to_version                  TEXT        NOT NULL,
    status                      TEXT        NOT NULL DEFAULT 'QUEUED',
    verdict                     TEXT,
    project_java_release        SMALLINT,
    required_java_release       SMALLINT,
    summary                     JSONB       NOT NULL DEFAULT '{}'::jsonb,
    error_message               TEXT,
    requested_at                TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at                  TIMESTAMPTZ,
    completed_at                TIMESTAMPTZ,
    row_version                 INTEGER     NOT NULL DEFAULT 0,
    CONSTRAINT pk_compatibility_analysis PRIMARY KEY (id),
    CONSTRAINT fk_compatibility_analysis_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT fk_compatibility_analysis_package FOREIGN KEY (package_id) REFERENCES software_package (id),
    CONSTRAINT ck_compatibility_analysis_status CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_compatibility_analysis_verdict CHECK (verdict IS NULL OR verdict IN ('COMPATIBLE', 'REVIEW', 'BREAKING')),
    CONSTRAINT ck_compatibility_analysis_verdict_when_done CHECK (status <> 'COMPLETED' OR verdict IS NOT NULL)
);
CREATE INDEX ix_compatibility_analysis_project ON compatibility_analysis (project_id, requested_at DESC);
CREATE INDEX ix_compatibility_analysis_package ON compatibility_analysis (package_id);

CREATE TABLE compatibility_finding (
    id              BIGINT GENERATED ALWAYS AS IDENTITY,
    analysis_id     BIGINT NOT NULL,
    kind            TEXT   NOT NULL,
    severity        TEXT   NOT NULL,
    symbol          TEXT   NOT NULL,
    detail          TEXT   NOT NULL,
    location        TEXT,
    evidence        JSONB  NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT pk_compatibility_finding PRIMARY KEY (id),
    CONSTRAINT fk_compatibility_finding_analysis FOREIGN KEY (analysis_id)
        REFERENCES compatibility_analysis (id) ON DELETE CASCADE,
    CONSTRAINT ck_compatibility_finding_kind CHECK (kind IN (
        'REMOVED_CLASS_USED_BY_SOURCE', 'REMOVED_MEMBER_USED_BY_SOURCE',
        'REMOVED_CLASS_USED_BY_DEPENDENCY', 'REMOVED_MEMBER_USED_BY_DEPENDENCY',
        'JDK_LEVEL_TOO_HIGH', 'MISSING_TRANSITIVE_CLASS', 'DEPENDENCY_VERSION_CONFLICT',
        'API_REMOVED_UNUSED', 'MAJOR_VERSION_JUMP', 'ANALYSIS_LIMITATION')),
    CONSTRAINT ck_compatibility_finding_severity CHECK (severity IN ('BLOCKER', 'MAJOR', 'MINOR', 'INFO'))
);
CREATE INDEX ix_compatibility_finding_analysis ON compatibility_finding (analysis_id);

-- -------------------------------------------------------------------------------------
-- Read model: open-issue roll-up per project (portfolio dashboard reads this)
-- -------------------------------------------------------------------------------------
CREATE VIEW project_risk_summary AS
SELECT p.id                                                                     AS project_id,
       p.slug,
       p.display_name,
       p.build_tool,
       p.java_release,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.severity = 'CRITICAL')    AS open_critical,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.severity = 'HIGH')        AS open_high,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.severity = 'MEDIUM')      AS open_medium,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.severity = 'LOW')         AS open_low,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.issue_type = 'DEPENDENCY') AS open_dependency,
       count(*) FILTER (WHERE i.status = 'OPEN' AND i.issue_type = 'CODE')      AS open_code,
       count(*) FILTER (WHERE i.status = 'RESOLVED')                            AS resolved,
       count(i.id)                                                              AS total_tracked,
       (SELECT max(s.scanned_at) FROM scan_snapshot s WHERE s.project_id = p.id) AS last_scanned_at
FROM project p
LEFT JOIN issue i ON i.project_id = p.id
GROUP BY p.id;
