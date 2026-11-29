-- Every jar each repository actually runs with (from `mvn dependency:tree`), with the jar that brings it in.
-- Snyk reports list only vulnerable jars; this inventory also has the safe versions, so the portfolio can answer
-- "does any repository already run kafka-clients 3.9.1 with Spring Boot 3.5 / under spring-kafka 3.3?".
CREATE TABLE repo_inventory (
    project_id   bigint      NOT NULL,
    status       text        NOT NULL,
    method       text,
    error        text,
    entries      integer     NOT NULL DEFAULT 0,
    boot_version text,
    resolved_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_repo_inventory PRIMARY KEY (project_id),
    CONSTRAINT fk_repo_inventory_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE,
    CONSTRAINT ck_repo_inventory_status CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'UNSUPPORTED'))
);

CREATE TABLE repo_dependency (
    project_id     bigint   NOT NULL,
    module         text     NOT NULL,
    coordinate     text     NOT NULL,
    version        text     NOT NULL,
    scope          text,
    depth          smallint NOT NULL,
    parent         text,
    parent_version text,
    root           text,
    root_version   text,
    CONSTRAINT fk_repo_dependency_project FOREIGN KEY (project_id) REFERENCES project (id) ON DELETE CASCADE
);
CREATE INDEX ix_repo_dependency_coordinate ON repo_dependency (coordinate, version);
CREATE INDEX ix_repo_dependency_project ON repo_dependency (project_id);
