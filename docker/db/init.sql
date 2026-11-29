-- Runs once, when the PostgreSQL container starts with an empty data volume.
-- The tables themselves are created by the backend on start (Flyway migrations in
-- backend/src/main/resources/db/migration), so the schema always matches the app version.

CREATE SCHEMA IF NOT EXISTS dashboard AUTHORIZATION CURRENT_USER;
ALTER DATABASE snyk_dashboard SET search_path TO dashboard, public;
ALTER DATABASE snyk_dashboard SET timezone TO 'UTC';
