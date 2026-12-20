-- V25 established recipient intent only when an initial event was retained.
ALTER TABLE forecast_job ADD COLUMN lane_admitted boolean NOT NULL DEFAULT false;
UPDATE forecast_job j SET lane_admitted=true WHERE EXISTS (
    SELECT 1 FROM forecast_lane_outbox o WHERE o.job_id=j.id AND o.kind='FORECAST'
);

CREATE FUNCTION protect_forecast_route_admission() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.lane_admitted IS DISTINCT FROM NEW.lane_admitted THEN
        RAISE EXCEPTION 'Forecast recipient admission is immutable';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER forecast_route_admission_immutable BEFORE UPDATE ON forecast_job
FOR EACH ROW EXECUTE FUNCTION protect_forecast_route_admission();

CREATE TABLE forecast_lane_retry (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id text NOT NULL REFERENCES forecast_lane_outbox(event_id),
    prior_attempts int NOT NULL CHECK (prior_attempts > 0),
    prior_reason text NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
