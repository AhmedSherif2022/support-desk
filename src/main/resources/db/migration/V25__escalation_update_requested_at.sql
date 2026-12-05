-- E5-S6 (Member 3): when the agent last asked SRE for an update; one request per hour.
ALTER TABLE escalation ADD COLUMN last_update_requested_at TIMESTAMPTZ;
