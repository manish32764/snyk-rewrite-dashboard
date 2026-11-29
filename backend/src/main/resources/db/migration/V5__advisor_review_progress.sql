-- A review first gathers binary compatibility evidence (javap/jdeps over the resolved classpath) for every jar
-- change in scope, then asks Claude. "progress" says which phase it is in; "evidence" summarises what was checked.
ALTER TABLE advisor_review
    ADD COLUMN progress TEXT,
    ADD COLUMN evidence JSONB;
