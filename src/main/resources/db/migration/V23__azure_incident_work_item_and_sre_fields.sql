-- E5-S2 and E5-S4 (Member 2).
-- V18 left the incident without work item columns (E5 was postponed). V22 gave the escalation the work item
-- columns. This migration adds what Member 2 needs on top of both.

-- ---- incident: its own Azure DevOps work item (key INCIDENT-<id> in the outbox)
ALTER TABLE incident ADD COLUMN work_item_id   BIGINT;
ALTER TABLE incident ADD COLUMN azure_state    VARCHAR(40);
ALTER TABLE incident ADD COLUMN azure_revision INT;
ALTER TABLE incident ADD COLUMN sync_status    VARCHAR(10);          -- null = no work item asked for yet
ALTER TABLE incident ADD CONSTRAINT ck_incident_sync CHECK (sync_status IS NULL OR sync_status IN ('PENDING', 'SYNCED', 'FAILED'));
CREATE UNIQUE INDEX uk_incident_work_item ON incident (work_item_id) WHERE work_item_id IS NOT NULL;

-- ---- escalation: what SRE reports back (E5-S4) and the incident the ticket joined (E5-S2)
ALTER TABLE escalation ADD COLUMN sre_owner            VARCHAR(200);
ALTER TABLE escalation ADD COLUMN latest_public_update TEXT;           -- only comments tagged public
ALTER TABLE escalation ADD COLUMN rca_summary          TEXT;           -- root cause, stored when Azure says Resolved
ALTER TABLE escalation ADD COLUMN incident_id          BIGINT REFERENCES incident (id);
CREATE INDEX ix_escalation_incident ON escalation (incident_id) WHERE incident_id IS NOT NULL;

-- AZURE_WEBHOOK_RECEIVED is already allowed by the audit check (V22): nothing to widen here.
