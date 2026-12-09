-- E7 guide authoring and review: the contract all four members build on.
-- guides gets the one-line description the library shows.
-- guide_versions gets the review trail (who wrote it, why, when it was submitted, who decided and when, the note,
-- the scheduled publish time, the version it was copied from) and the draft's own match rules, so editing a draft
-- never changes how the live guide is matched.
-- The state check gains SCHEDULED: approved with a publish time, waiting for ScheduledPublishJob.

ALTER TABLE guides ADD COLUMN description VARCHAR(300);

ALTER TABLE guide_versions
    ADD COLUMN author_id           BIGINT      REFERENCES users (id),
    ADD COLUMN change_reason       VARCHAR(500),
    ADD COLUMN submitted_at        TIMESTAMPTZ,
    ADD COLUMN reviewed_by_id      BIGINT      REFERENCES users (id),
    ADD COLUMN reviewed_at         TIMESTAMPTZ,
    ADD COLUMN review_note         VARCHAR(1000),
    ADD COLUMN publish_at          TIMESTAMPTZ,
    ADD COLUMN based_on_version_id BIGINT      REFERENCES guide_versions (id),
    ADD COLUMN match_rules         JSONB;

-- SCHEDULED joins the states. RETIRED keeps its meaning: an archived version the runs are still pinned to.
ALTER TABLE guide_versions DROP CONSTRAINT ck_guide_versions_state;
ALTER TABLE guide_versions ADD CONSTRAINT ck_guide_versions_state
    CHECK (state IN ('DRAFT', 'IN_REVIEW', 'SCHEDULED', 'LIVE', 'RETIRED'));

-- ScheduledPublishJob asks for the versions whose time has come, once a minute.
CREATE INDEX ix_guide_versions_due ON guide_versions (publish_at) WHERE state = 'SCHEDULED';


-- Audit: the E7 actions for all four members, widened once so their migrations never fight over the check (V22's DO block).
DO $$
DECLARE
    old_values TEXT[];
    new_values TEXT[];
BEGIN
    SELECT array_agg(DISTINCT m[1])
    INTO old_values
    FROM pg_constraint c,
         regexp_matches(pg_get_constraintdef(c.oid), '''([A-Z_]+)''', 'g') AS m
    WHERE c.conname = 'ck_audit_logs_action';

    new_values := ARRAY(SELECT DISTINCT unnest(
            COALESCE(old_values, ARRAY[]::TEXT[]) || ARRAY['GUIDE_DRAFT_CREATED', 'GUIDE_SUBMITTED',
                'GUIDE_SENT_BACK', 'GUIDE_SELF_APPROVAL_BLOCKED', 'GUIDE_SCHEDULED', 'GUIDE_PUBLISHED',
                'GUIDE_ROLLED_BACK']));

    ALTER TABLE audit_logs DROP CONSTRAINT IF EXISTS ck_audit_logs_action;
    EXECUTE format('ALTER TABLE audit_logs ADD CONSTRAINT ck_audit_logs_action CHECK (action IN (%s))',
                   (SELECT string_agg(quote_literal(v), ', ' ORDER BY v) FROM unnest(new_values) AS v));
END
$$;
