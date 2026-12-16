-- E8-S1: an error code with no rule now opens a ticket in Triage for the Guide Admin instead of being skipped.
-- A triage ticket keeps the normal lifecycle (an agent who finds it through search can still work and escalate it),
-- but it stays out of the agent queue, incident grouping, service health and the SLA job until a rule is saved.

ALTER TABLE tickets
    ADD COLUMN triage BOOLEAN NOT NULL DEFAULT FALSE;

-- The Triage screen reads open triage tickets only: a small partial index.
CREATE INDEX ix_tickets_triage ON tickets (error_code, created_at) WHERE triage;

-- The category triage tickets are filed under until a rule gives them a real one. Inactive, so agents never pick it
-- when they create a ticket by hand.
INSERT INTO ticket_categories (code, name, default_priority, active, created_at, updated_at)
VALUES ('UNCLASSIFIED', 'Unclassified', 'MEDIUM', FALSE, now(), now())
ON CONFLICT (code) DO NOTHING;

INSERT INTO ticket_categories (code, name, parent_id, default_priority, active, created_at, updated_at)
SELECT 'UNKNOWN_ERROR', 'Unknown error', id, 'MEDIUM', FALSE, now(), now()
FROM ticket_categories WHERE code = 'UNCLASSIFIED'
ON CONFLICT (code) DO NOTHING;
