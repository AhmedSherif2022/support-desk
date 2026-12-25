-- E9-S1: the Team Leader role, and which leader each agent reports to.

ALTER TABLE users DROP CONSTRAINT ck_users_role;
ALTER TABLE users ADD CONSTRAINT ck_users_role CHECK (role IN ('AGENT', 'GUIDE_ADMIN', 'REVIEWER', 'TEAM_LEADER'));

-- Null: no leader, so nobody is told.
ALTER TABLE users ADD COLUMN team_leader_id BIGINT REFERENCES users (id) ON DELETE SET NULL;