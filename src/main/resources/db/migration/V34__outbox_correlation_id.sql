-- E10-S2: the correlation ID of the request (or job run) that queued the call to Azure. The worker sends the message
-- later, under this same ID, so one search in the logs shows the agent's click and the call to Azure.
ALTER TABLE azure_outbox ADD COLUMN correlation_id VARCHAR(36);
