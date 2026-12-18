CREATE TABLE market_candle_revision (
    scope varchar(16) NOT NULL CHECK (scope IN ('SYNTHETIC','AUTHORITATIVE')),
    security_id uuid NOT NULL,
    minutes smallint NOT NULL CHECK (minutes IN (1,5,15)),
    bucket_from timestamptz(6) NOT NULL,
    revision bigint NOT NULL CHECK (revision > 0),
    predecessor bigint,
    source_cut timestamptz(6) NOT NULL,
    recorded_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    evidence_sha256 varchar(64) NOT NULL,
    body jsonb NOT NULL,
    PRIMARY KEY (scope,security_id,minutes,bucket_from,revision),
    CHECK ((revision=1 AND predecessor IS NULL) OR (revision>1 AND predecessor=revision-1))
);
