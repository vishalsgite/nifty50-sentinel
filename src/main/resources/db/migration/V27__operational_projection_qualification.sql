CREATE TABLE operational_forecast_cut (
    basket_revision uuid PRIMARY KEY,
    predecessor uuid,
    profile text NOT NULL CHECK (profile IN ('MARKET_ONLY','FINANCIAL','GMIE_SYNTHETIC')),
    source_witness timestamptz NOT NULL,
    market_boundary timestamptz NOT NULL,
    source_knowledge timestamptz NOT NULL,
    approval uuid NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL,
    disposition text NOT NULL CHECK (disposition IN ('WITHHELD','CONTEXT_ONLY','SOURCE_CLOSED')),
    projection jsonb,
    projection_digest text CHECK (projection_digest ~ '^[0-9a-f]{64}$'),
    assembly_nanos bigint NOT NULL CHECK (assembly_nanos>=0),
    CHECK (source_witness>=source_knowledge AND source_knowledge>=market_boundary),
    CHECK (recorded_at>=source_witness),
    CHECK (projection IS NULL OR octet_length(projection::text)<=4194304)
);
CREATE INDEX operational_cut_expiry ON operational_forecast_cut(expires_at) WHERE projection IS NOT NULL;

CREATE TABLE operational_forecast_obligation (
    basket_revision uuid NOT NULL REFERENCES operational_forecast_cut(basket_revision),
    horizon text NOT NULL CHECK (horizon IN ('M1','M3','M5','M10','M15','M25','M30','M60','REMAINING_SESSION')),
    subject text NOT NULL,
    target_at timestamptz,
    authority_disposition text NOT NULL CHECK (authority_disposition IN ('SOURCE_MISSING','MODEL_COMPATIBILITY_UNPROVED')),
    timing_disposition text NOT NULL CHECK (timing_disposition IN
        ('UNQUALIFIED_SEGMENT','OUTSIDE_SEGMENT','LATE_FOR_TARGET','NOT_KNOWN_BY_DECISION','TIMELY')),
    disposition text NOT NULL CHECK (disposition='WITHHELD'),
    PRIMARY KEY (basket_revision,horizon,subject)
);
CREATE INDEX basket_projection_scan ON basket_fixture_revision(available_at,id) WHERE available_at IS NOT NULL;

CREATE FUNCTION protect_operational_projection() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (to_jsonb(OLD)-'projection') IS DISTINCT FROM (to_jsonb(NEW)-'projection')
       OR OLD.projection IS NULL OR NEW.projection IS NOT NULL OR OLD.expires_at>clock_timestamp() THEN
        RAISE EXCEPTION 'Operational projection is immutable until retention purge';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER operational_projection_immutable BEFORE UPDATE ON operational_forecast_cut
FOR EACH ROW EXECUTE FUNCTION protect_operational_projection();
