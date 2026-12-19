CREATE TABLE technical_live_checkpoint (
    listing uuid NOT NULL,
    candle_interval text NOT NULL CHECK (candle_interval IN ('MINUTE','FIVE_MINUTES','FIFTEEN_MINUTES')),
    market_cut timestamptz(6) NOT NULL,
    input_cut timestamptz(6) NOT NULL,
    recorded_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    retain_until timestamptz(6) NOT NULL,
    result_id uuid NOT NULL REFERENCES calculation_revision(id),
    dispatch_grant_id uuid NOT NULL,
    policy text NOT NULL,
    body text NOT NULL CHECK (octet_length(body) <= 4194304),
    PRIMARY KEY(listing,candle_interval)
);
CREATE INDEX technical_live_checkpoint_expiry ON technical_live_checkpoint(retain_until);

CREATE INDEX technical_candle_prefix_revision
    ON market_candle_revision(security_id,minutes,recorded_at,bucket_from)
    WHERE scope='SYNTHETIC';

-- Per-series commit order also detects a candle transaction whose source or record time precedes
-- an earlier frozen cut, but whose committed row was absent from that checkpoint's snapshot.
ALTER TABLE market_candle_revision ADD COLUMN checkpoint_generation bigint NOT NULL DEFAULT 0;
CREATE TABLE technical_candle_progress (
    security_id uuid NOT NULL,
    minutes smallint NOT NULL,
    generation bigint NOT NULL,
    PRIMARY KEY(security_id,minutes)
);
CREATE FUNCTION stamp_technical_candle_generation() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    INSERT INTO technical_candle_progress AS progress(security_id,minutes,generation)
    VALUES (NEW.security_id,NEW.minutes,1)
    ON CONFLICT (security_id,minutes) DO UPDATE SET generation=progress.generation+1
    RETURNING generation INTO NEW.checkpoint_generation;
    RETURN NEW;
END $$;
CREATE TRIGGER stamp_technical_candle_generation
BEFORE INSERT ON market_candle_revision
FOR EACH ROW WHEN (NEW.scope='SYNTHETIC') EXECUTE FUNCTION stamp_technical_candle_generation();

CREATE INDEX technical_candle_prefix_generation
    ON market_candle_revision(security_id,minutes,checkpoint_generation,bucket_from)
    WHERE scope='SYNTHETIC';
