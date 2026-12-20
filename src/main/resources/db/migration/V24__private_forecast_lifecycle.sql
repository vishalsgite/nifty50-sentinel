CREATE TABLE forecast_authority (
    id text PRIMARY KEY CHECK (id ~ '^[0-9a-f]{64}$'),
    kind text NOT NULL CHECK (kind IN ('MODEL','CUT')),
    registration jsonb NOT NULL,
    published_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > published_at),
    predecessor text REFERENCES forecast_authority(id),
    revoked_at timestamptz,
    successor text UNIQUE REFERENCES forecast_authority(id),
    CHECK (successor IS NULL OR successor <> id)
);

CREATE TABLE forecast_job (
    id uuid PRIMARY KEY,
    cut_id text NOT NULL REFERENCES forecast_authority(id),
    model_id text NOT NULL REFERENCES forecast_authority(id),
    horizon text NOT NULL,
    profile text NOT NULL CHECK (profile = 'MARKET_ONLY'),
    predecessor uuid REFERENCES forecast_job(id),
    state text NOT NULL CHECK (state IN ('PENDING','RUNNING','PREPARED','ISSUED','WITHHELD','FAILED','WITHDRAWN')),
    attempt integer NOT NULL DEFAULT 0,
    fence uuid,
    lease_until timestamptz,
    scheduled_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    started_at timestamptz,
    persisted_at timestamptz,
    visible_at timestamptz,
    reason text,
    result jsonb,
    result_digest text,
    inference_nanos bigint,
    validation_nanos bigint,
    UNIQUE (cut_id, model_id, horizon, profile),
    CHECK ((result IS NULL) = (result_digest IS NULL)),
    CHECK (visible_at IS NULL OR (result IS NOT NULL AND visible_at >= persisted_at))
);
CREATE INDEX forecast_job_dispatch ON forecast_job (state, scheduled_at, id)
    WHERE state IN ('PENDING','RUNNING','PREPARED');

-- Settlement custody is independent of forecast publication. Each revision is append-only.
CREATE TABLE forecast_outcome_evidence (
    job_id uuid NOT NULL REFERENCES forecast_job(id),
    subject text NOT NULL,
    revision text NOT NULL CHECK (revision ~ '^[0-9a-f]{64}$'),
    predecessor text,
    disposition text NOT NULL CHECK (disposition IN ('MATURE','MISSING','UNQUALIFIED')),
    observed_as_of bigint NOT NULL,
    evidence_expires_at timestamptz NOT NULL,
    registered_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    witnessed_at timestamptz,
    PRIMARY KEY (job_id, subject, revision),
    FOREIGN KEY (job_id, subject, predecessor) REFERENCES forecast_outcome_evidence(job_id,subject,revision),
    UNIQUE (job_id,subject,predecessor),
    CHECK (witnessed_at IS NULL OR witnessed_at >= registered_at)
);
CREATE UNIQUE INDEX forecast_outcome_root ON forecast_outcome_evidence(job_id,subject) WHERE predecessor IS NULL;

CREATE INDEX forecast_outcome_unwitnessed ON forecast_outcome_evidence(registered_at) WHERE witnessed_at IS NULL;

-- A settlement curator can append evidence. The service can only add its post-commit witness.
CREATE FUNCTION protect_forecast_outcome() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR OLD.witnessed_at IS NOT NULL OR NEW.witnessed_at IS NULL
        OR (to_jsonb(OLD)-'witnessed_at') IS DISTINCT FROM (to_jsonb(NEW)-'witnessed_at') THEN
        RAISE EXCEPTION 'Forecast outcome evidence is immutable';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER forecast_outcome_immutable BEFORE UPDATE OR DELETE ON forecast_outcome_evidence
FOR EACH ROW EXECUTE FUNCTION protect_forecast_outcome();

CREATE FUNCTION protect_forecast_result() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (OLD.cut_id, OLD.model_id, OLD.horizon, OLD.profile, OLD.predecessor, OLD.scheduled_at)
          IS DISTINCT FROM (NEW.cut_id, NEW.model_id, NEW.horizon, NEW.profile, NEW.predecessor, NEW.scheduled_at)
       OR (OLD.result IS NOT NULL AND (OLD.result,OLD.result_digest,OLD.persisted_at)
          IS DISTINCT FROM (NEW.result,NEW.result_digest,NEW.persisted_at))
       OR (OLD.visible_at IS NOT NULL AND OLD.visible_at IS DISTINCT FROM NEW.visible_at) THEN
        RAISE EXCEPTION 'Forecast identity and persisted evidence are immutable';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER forecast_result_immutable BEFORE UPDATE ON forecast_job
FOR EACH ROW EXECUTE FUNCTION protect_forecast_result();

CREATE FUNCTION protect_forecast_registration() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(OLD)-'revoked_at'-'successor') IS DISTINCT FROM (to_jsonb(NEW)-'revoked_at'-'successor')
       OR (OLD.revoked_at IS NOT NULL AND OLD.revoked_at IS DISTINCT FROM NEW.revoked_at)
       OR (OLD.successor IS NOT NULL AND OLD.successor IS DISTINCT FROM NEW.successor) THEN
        RAISE EXCEPTION 'Forecast registration and withdrawal are immutable';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER forecast_registration_immutable BEFORE UPDATE ON forecast_authority
FOR EACH ROW EXECUTE FUNCTION protect_forecast_registration();
