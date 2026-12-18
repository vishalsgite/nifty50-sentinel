CREATE TABLE market_owner (
    scope varchar(16) PRIMARY KEY CHECK (scope IN ('SYNTHETIC','AUTHORITATIVE')),
    owner_id uuid,
    process_epoch bigint NOT NULL DEFAULT 0,
    transport_epoch bigint NOT NULL DEFAULT 0,
    generation bigint NOT NULL DEFAULT 0,
    revision bigint NOT NULL DEFAULT -1,
    session_id uuid,
    authorized_until timestamptz(6)
);

CREATE TABLE market_receipt (
    id uuid PRIMARY KEY,
    scope varchar(16) NOT NULL REFERENCES market_owner(scope),
    owner_id uuid NOT NULL,
    process_epoch bigint NOT NULL,
    transport_epoch bigint NOT NULL,
    frame_seq bigint NOT NULL,
    packet_no integer NOT NULL,
    received_at timestamptz(6) NOT NULL,
    disposition varchar(16) NOT NULL CHECK (disposition IN ('ACCEPTED','DUPLICATE','REJECTED')),
    observation_id uuid,
    reason varchar(48),
    UNIQUE (scope,process_epoch,transport_epoch,frame_seq,packet_no),
    CHECK ((disposition = 'ACCEPTED' AND observation_id IS NOT NULL AND observation_id = id AND reason IS NULL)
         OR (disposition = 'DUPLICATE' AND observation_id IS NOT NULL AND reason = 'ADJACENT_SNAPSHOT')
         OR (disposition = 'REJECTED' AND observation_id IS NULL AND reason IS NOT NULL))
);
CREATE INDEX market_receipt_scope_age ON market_receipt(scope, received_at);

CREATE TABLE market_observation (
    received_at timestamptz(6) NOT NULL,
    id uuid NOT NULL REFERENCES market_receipt(id),
    scope varchar(16) NOT NULL,
    security_id uuid NOT NULL,
    exchange_at timestamptz(6),
    last_trade_at timestamptz(6),
    reference_edition uuid NOT NULL REFERENCES reference_edition(id),
    retain_until timestamptz(6) NOT NULL,
    body jsonb NOT NULL,
    PRIMARY KEY (received_at,id),
    CHECK (retain_until > received_at)
);
CREATE INDEX market_observation_security_clock ON market_observation(scope,security_id,exchange_at,received_at,id);

-- The installer can pre-provision TimescaleDB in the Sentinel database.
DO $$
DECLARE
    extension_schema text;
BEGIN
    SELECT n.nspname INTO extension_schema
    FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace WHERE e.extname = 'timescaledb';
    IF extension_schema IS NOT NULL THEN
        EXECUTE format(
            'SELECT %I.create_hypertable(%L::regclass,%L,chunk_time_interval=>INTERVAL ''1 day'')',
            extension_schema, format('%I.market_observation',current_schema()), 'received_at');
    END IF;
END $$;

CREATE TABLE market_tail (
    scope varchar(16) NOT NULL,
    security_id uuid NOT NULL,
    generation bigint NOT NULL,
    session_id uuid NOT NULL,
    edition_id uuid NOT NULL,
    fingerprint varchar(64) NOT NULL,
    last_received timestamptz(6) NOT NULL,
    observation_id uuid NOT NULL REFERENCES market_receipt(id),
    PRIMARY KEY (scope,security_id)
);

CREATE TABLE market_outbox (
    sequence bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id uuid NOT NULL UNIQUE REFERENCES market_receipt(id),
    received_at timestamptz(6) NOT NULL,
    scope varchar(16) NOT NULL,
    key uuid NOT NULL,
    durable_seen_at timestamptz(6),
    acknowledged_at timestamptz(6),
    topic varchar(160),
    partition_id integer,
    broker_offset bigint,
    terminal_reason varchar(48),
    replay_count integer NOT NULL DEFAULT 0,
    CHECK (acknowledged_at IS NULL OR (durable_seen_at IS NOT NULL AND topic IS NOT NULL
            AND partition_id IS NOT NULL AND broker_offset IS NOT NULL AND terminal_reason IS NULL))
);
CREATE INDEX market_outbox_pending ON market_outbox(scope,sequence)
    WHERE acknowledged_at IS NULL AND terminal_reason IS NULL;

CREATE TABLE market_gap (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scope varchar(16) NOT NULL,
    process_epoch bigint NOT NULL,
    transport_epoch bigint,
    noticed_at timestamptz(6) NOT NULL,
    reason varchar(48) NOT NULL,
    minimum_frames bigint CHECK (minimum_frames >= 0)
);
