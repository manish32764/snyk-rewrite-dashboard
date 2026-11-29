-- Repositories added from a local folder, a list of Git URLs or an Excel sheet, and how far each got through
-- clone -> Snyk scan -> dependency inventory -> unused-dependency analysis. Access tokens are never stored.
CREATE TABLE repo_import (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source       TEXT        NOT NULL CHECK (source IN ('FOLDER', 'GIT')),
    slug         TEXT        NOT NULL,
    source_url   TEXT,
    local_path   TEXT,
    status       TEXT        NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'FAILED')),
    step         TEXT,
    notes        TEXT,
    error        TEXT,
    project_id   BIGINT REFERENCES project (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at  TIMESTAMPTZ
);
CREATE INDEX ix_repo_import_created ON repo_import (created_at DESC);
