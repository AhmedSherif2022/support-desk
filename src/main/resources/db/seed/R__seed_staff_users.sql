-- Staff accounts for local development. Internal system: there is no sign-up, accounts are seeded.
-- Loaded only on the "local" profile (spring.flyway.locations in application-local.yml), never in prod.
-- Repeatable migration: Flyway re-runs it whenever this file changes; ON CONFLICT only refreshes the hash and full name.
-- Password for all four: Password123!  Stored as BCrypt (cost 10) of SHA-256(Password123!), because the
-- browser sends the SHA-256, never the password itself.
INSERT INTO users (username, password_hash, full_name, email, mobile_number, role, created_at, updated_at)
VALUES ('mona.hassan',    '$2a$10$m4jvxPe7GKccw/A8eO8Bau7nYzRr2k1My5YNt.NhggDLfMLWIjN/i', 'Mona Hassan',    'mona@supportdesk.local',    '+201000000101', 'AGENT',       now(), now()),
       ('youssef.waleed', '$2a$10$m4jvxPe7GKccw/A8eO8Bau7nYzRr2k1My5YNt.NhggDLfMLWIjN/i', 'Youssef Waleed', 'youssef@supportdesk.local', '+201000000102', 'GUIDE_ADMIN', now(), now()),
       ('nour.ibrahim',   '$2a$10$m4jvxPe7GKccw/A8eO8Bau7nYzRr2k1My5YNt.NhggDLfMLWIjN/i', 'Nour Ibrahim',   'nour@supportdesk.local',    '+201000000103', 'REVIEWER',    now(), now()),
       ('laila.farouk',   '$2a$10$m4jvxPe7GKccw/A8eO8Bau7nYzRr2k1My5YNt.NhggDLfMLWIjN/i', 'Laila Farouk',   'laila@supportdesk.local',   '+201000000104', 'TEAM_LEADER', now(), now())
ON CONFLICT (username) DO UPDATE SET password_hash = EXCLUDED.password_hash,   -- move old local rows to the new hash
                                     full_name     = EXCLUDED.full_name;

-- E9: Laila leads the demo agent.
UPDATE users SET team_leader_id = (SELECT id FROM users WHERE username = 'laila.farouk')
WHERE username = 'mona.hassan';
