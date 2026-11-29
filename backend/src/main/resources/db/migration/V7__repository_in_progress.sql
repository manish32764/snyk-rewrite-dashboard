-- Repositories a team is working on right now. The open counts at the moment work started are the baseline that
-- progress ("fixed since we started") is measured against; they never change while the repository stays marked.
CREATE TABLE repository_in_progress (
    project_id         BIGINT      NOT NULL,
    note               TEXT,
    started_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    baseline_critical  INTEGER     NOT NULL,
    baseline_high      INTEGER     NOT NULL,
    baseline_medium    INTEGER     NOT NULL,
    baseline_low       INTEGER     NOT NULL,
    CONSTRAINT pk_repository_in_progress PRIMARY KEY (project_id),
    CONSTRAINT fk_repository_in_progress_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_repository_in_progress_note CHECK (note IS NULL OR length(note) <= 500),
    CONSTRAINT ck_repository_in_progress_baseline CHECK (baseline_critical >= 0 AND baseline_high >= 0
        AND baseline_medium >= 0 AND baseline_low >= 0)
);
