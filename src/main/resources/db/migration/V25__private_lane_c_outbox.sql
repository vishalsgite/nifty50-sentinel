CREATE TABLE forecast_lane_route (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    topic text NOT NULL CHECK (topic ~ '^sentinel[.]fixture[.]lane-c[.][a-z0-9-]{6,48}$'),
    recipient text NOT NULL CHECK (recipient ~ '^fixture-[a-z0-9-]{3,48}$'),
    key_id text NOT NULL CHECK (key_id ~ '^[0-9a-f]{64}$'),
    expires_at timestamptz NOT NULL
);

CREATE TABLE forecast_lane_outbox (
    revision bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id text NOT NULL UNIQUE CHECK (event_id ~ '^[0-9a-f]{64}$'),
    job_id uuid NOT NULL REFERENCES forecast_job(id),
    kind text NOT NULL CHECK (kind IN ('FORECAST','INVALIDATION','OUTCOME')),
    item text NOT NULL,
    payload jsonb NOT NULL,
    state text NOT NULL CHECK (state IN ('PENDING','SENDING','SENT','SUPPRESSED','FAILED')),
    attempts int NOT NULL DEFAULT 0,
    fence uuid,
    lease_until timestamptz,
    next_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    first_claimed_at timestamptz,
    kafka_committed_at timestamptz,
    kafka_partition int,
    kafka_offset bigint,
    reason text,
    UNIQUE(job_id,item)
);
CREATE INDEX forecast_outbox_dispatch ON forecast_lane_outbox(next_at,revision)
    WHERE state IN ('PENDING','SENDING');
CREATE INDEX forecast_outbox_identity ON forecast_lane_outbox(job_id,revision)
    WHERE state IN ('PENDING','SENDING');

CREATE FUNCTION protect_forecast_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (OLD.revision,OLD.event_id,OLD.job_id,OLD.kind,OLD.item,OLD.payload,OLD.created_at)
           IS DISTINCT FROM (NEW.revision,NEW.event_id,NEW.job_id,NEW.kind,NEW.item,NEW.payload,NEW.created_at)
       OR (OLD.state IN ('SENT','SUPPRESSED') AND to_jsonb(OLD) IS DISTINCT FROM to_jsonb(NEW)) THEN
        RAISE EXCEPTION 'Forecast event evidence is immutable';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER forecast_event_immutable BEFORE UPDATE ON forecast_lane_outbox
FOR EACH ROW EXECUTE FUNCTION protect_forecast_event();
