-- Enrollment is separate from forecast admission. V28 inputs retain their original identities.
CREATE TABLE prospective_decision (
    model_id text NOT NULL REFERENCES forecast_authority(id),
    decision timestamptz NOT NULL,
    grant_digest text NOT NULL CHECK (grant_digest ~ '^[a-f0-9]{64}$'),
    calendar_sha256 text NOT NULL CHECK (calendar_sha256 ~ '^[a-f0-9]{64}$'),
    session_start timestamptz NOT NULL,
    session_end timestamptz NOT NULL,
    approval_expiry timestamptz NOT NULL,
    horizons text[] NOT NULL CHECK (cardinality(horizons) BETWEEN 1 AND 9),
    company_subjects smallint NOT NULL DEFAULT 50 CHECK (company_subjects=50),
    index_subjects smallint NOT NULL DEFAULT 1 CHECK (index_subjects=1),
    enrolled_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    attempted_at timestamptz,
    attempt_active boolean NOT NULL DEFAULT false,
    last_failure text CHECK (last_failure IN ('WITHHELD','SOURCE_UNAVAILABLE','AUTHORITY_UNAVAILABLE',
                                                'QUEUE_UNAVAILABLE','RUNTIME_UNAVAILABLE')),
    disposition text NOT NULL DEFAULT 'SCHEDULED' CHECK (disposition IN (
        'SCHEDULED','FROZEN','WITHHELD','SOURCE_UNAVAILABLE','AUTHORITY_UNAVAILABLE',
        'QUEUE_UNAVAILABLE','MISSED_DEADLINE','RUNTIME_UNAVAILABLE')),
    finalized_at timestamptz,
    cut_id text UNIQUE REFERENCES prospective_forecast_input(id),
    PRIMARY KEY (model_id,decision),
    CHECK (session_start<decision AND decision<session_end AND decision<approval_expiry),
    CHECK ((disposition='SCHEDULED')=(finalized_at IS NULL)),
    CHECK ((disposition='FROZEN')=(cut_id IS NOT NULL)),
    CHECK (finalized_at IS NULL OR finalized_at>=decision)
);

CREATE INDEX prospective_decision_open ON prospective_decision(decision)
    WHERE disposition='SCHEDULED';

CREATE FUNCTION protect_prospective_decision() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP='DELETE' OR OLD.disposition<>'SCHEDULED'
        OR (to_jsonb(OLD)-'attempted_at'-'attempt_active'-'last_failure'-'disposition'-'finalized_at'-'cut_id')
          IS DISTINCT FROM (to_jsonb(NEW)-'attempted_at'-'attempt_active'-'last_failure'-'disposition'-'finalized_at'-'cut_id')
        OR (OLD.attempted_at IS NOT NULL AND (NEW.attempted_at IS NULL OR NEW.attempted_at<OLD.attempted_at))
        OR (NEW.cut_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM prospective_forecast_input p WHERE p.id=NEW.cut_id
            AND p.model_id=NEW.model_id AND p.decision=NEW.decision)) THEN
        RAISE EXCEPTION 'Scheduled decision identity and terminal disposition are immutable';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER prospective_decision_immutable BEFORE UPDATE OR DELETE ON prospective_decision
    FOR EACH ROW EXECUTE FUNCTION protect_prospective_decision();
