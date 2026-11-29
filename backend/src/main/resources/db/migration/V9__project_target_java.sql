-- The Java release the team decided to move the repository to (Upgrade planner, step 1). Null = no decision yet.
-- Compatibility findings about the Java level are judged against it: a library that needs Java 17 is not a
-- blocker for a repository planned to move to Java 21, it is a prerequisite.
ALTER TABLE project ADD COLUMN target_java_release smallint
    CONSTRAINT ck_project_target_java CHECK (target_java_release IS NULL OR target_java_release BETWEEN 1 AND 99);
