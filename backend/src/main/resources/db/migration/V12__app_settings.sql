-- Team-wide settings that every screen must agree on (e.g. how repository similarity is calculated).
CREATE TABLE app_setting (
    key        text        NOT NULL,
    value      jsonb       NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pk_app_setting PRIMARY KEY (key)
);
