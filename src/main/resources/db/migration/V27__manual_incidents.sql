-- Manual incidents: an agent can open an incident by hand, not only the monitor job.
-- Existing rows are automatic (source AUTO). Manual ones carry a title, an optional description and who opened them.
-- The one-OPEN-per-error-code-and-platform rule (uk_incident_open_group) applies to both kinds.
ALTER TABLE incident ADD COLUMN source        VARCHAR(10)   NOT NULL DEFAULT 'AUTO';
ALTER TABLE incident ADD COLUMN title         VARCHAR(150);
ALTER TABLE incident ADD COLUMN description   VARCHAR(1000);
ALTER TABLE incident ADD COLUMN created_by_id BIGINT        REFERENCES users (id);

ALTER TABLE incident ADD CONSTRAINT ck_incident_source CHECK (source IN ('AUTO', 'MANUAL'));
ALTER TABLE incident ADD CONSTRAINT ck_incident_manual_fields
    CHECK (source = 'AUTO' OR (title IS NOT NULL AND created_by_id IS NOT NULL));
