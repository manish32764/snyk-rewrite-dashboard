-- Grouped upgrade solutions: a plan item can be a Spring Boot bump, a release train, a parent upgrade or a Java
-- migration that fixes many jars at once. The solution (members, build change, notes) is kept as JSON because it
-- is read and written as a whole; prerequisites order items across phases (e.g. Boot 2.7 before Boot 3).
ALTER TABLE remediation_plan_item
    ADD COLUMN solution      JSONB  NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN prerequisites TEXT[] NOT NULL DEFAULT '{}';

COMMENT ON COLUMN remediation_plan_item.solution IS
    'WorkItem.Solution: type, step, how, members [{packageName, fromVersion, toVersion, direct, via, fixes}], notes, requiredJava, jakarta';

-- The issues an item fixes. Issue identity is version-independent, so "all of these resolved" is the exact,
-- scan-proven definition of done - also for multi-step upgrades whose jars already moved once.
ALTER TABLE remediation_plan_item
    ADD COLUMN issue_ids BIGINT[] NOT NULL DEFAULT '{}';
