-- Mark each retained outbox witness separately for each registered calculation lane.
-- Work and the checkpoint commit together; the outbox witness itself never waits for analytics.
DROP TRIGGER calculation_market_witness ON market_outbox;

ALTER TABLE market_outbox
    ADD COLUMN live_calculation_checked boolean NOT NULL DEFAULT false,
    ADD COLUMN price_calculation_checked boolean NOT NULL DEFAULT false;

CREATE INDEX market_outbox_live_calculation_pending ON market_outbox(durable_seen_at,sequence)
    WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL AND NOT live_calculation_checked;
CREATE INDEX market_outbox_price_calculation_pending ON market_outbox(durable_seen_at,sequence)
    WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL AND NOT price_calculation_checked;

ALTER TABLE calculation_dispatch_grant ADD COLUMN grant_id uuid NOT NULL DEFAULT gen_random_uuid();
CREATE TABLE calculation_dispatch_registration (
    kind text PRIMARY KEY CHECK (kind IN ('LIVE','HISTORY','FINANCIAL','PRICE'))
);
INSERT INTO calculation_dispatch_registration(kind) SELECT kind FROM calculation_dispatch_grant;
ALTER TABLE calculation_work
    ADD COLUMN lease_grant_id uuid,
    ADD COLUMN source_available_at timestamptz(6),
    ADD COLUMN source_order bigint,
    ADD COLUMN first_claimed_at timestamptz(6),
    ADD COLUMN dirty_from timestamptz(6);
ALTER TABLE calculation_revision ADD COLUMN dispatch_kind text
    CHECK (dispatch_kind IN ('LIVE','HISTORY','FINANCIAL','PRICE'));

CREATE FUNCTION rotate_calculation_grant() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.until_at<OLD.until_at OR OLD.until_at<=clock_timestamp()
        OR OLD.cadence_seconds<>NEW.cadence_seconds THEN
        NEW.grant_id:=gen_random_uuid();
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER calculation_grant_rotation BEFORE UPDATE ON calculation_dispatch_grant
FOR EACH ROW EXECUTE FUNCTION rotate_calculation_grant();

CREATE FUNCTION reconcile_witnessed_market(lane text,page_size integer) RETURNS integer
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    observed timestamptz := clock_timestamp();
    cadence integer;
    checked integer;
BEGIN
    IF lane NOT IN ('LIVE','PRICE') OR page_size NOT BETWEEN 1 AND 1024 THEN
        RAISE EXCEPTION 'Invalid market reconciliation bounds';
    END IF;
    SELECT cadence_seconds INTO cadence FROM calculation_dispatch_grant
    WHERE kind=lane AND until_at>observed FOR SHARE;
    IF cadence IS NULL THEN RETURN 0; END IF;

    WITH pending AS MATERIALIZED (
        SELECT x.sequence,x.id,x.received_at,x.durable_seen_at
        FROM market_outbox x
        WHERE x.scope='SYNTHETIC' AND x.durable_seen_at IS NOT NULL
          AND ((lane='LIVE' AND NOT x.live_calculation_checked) OR (lane='PRICE' AND NOT x.price_calculation_checked))
        ORDER BY x.durable_seen_at,x.sequence LIMIT page_size FOR UPDATE SKIP LOCKED
    ), witnessed AS MATERIALIZED (
        SELECT p.sequence,o.id,o.retain_until,o.exchange_at,p.durable_seen_at,
            (o.body#>>'{instrument,listingId}')::uuid AS listing,
            (o.body#>>'{instrument,issuerId}')::uuid AS issuer,
            (o.body#>>'{session,from}')::timestamptz AS starts,
            (o.body#>>'{session,to}')::timestamptz AS ends
        FROM pending p JOIN market_observation o ON o.received_at=p.received_at AND o.id=p.id
        WHERE o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS')
          AND o.exchange_at IS NOT NULL AND o.retain_until>observed
    ), candidates AS (
        SELECT w.listing AS subject,m.minutes::text AS variant,
            date_bin(make_interval(mins=>m.minutes),w.exchange_at,w.starts)+make_interval(mins=>m.minutes) AS cut,
            w.id,w.retain_until,w.sequence,w.ends,w.durable_seen_at
        FROM witnessed w CROSS JOIN (VALUES (1),(5),(15)) AS m(minutes) WHERE lane='LIVE'
        UNION ALL
        SELECT w.issuer,w.listing::text,
            date_bin(make_interval(secs=>cadence),w.exchange_at,'2000-01-01T00:00:00Z'::timestamptz)
                +make_interval(secs=>cadence),
            w.id,w.retain_until,w.sequence,NULL,w.durable_seen_at
        FROM witnessed w WHERE lane='PRICE'
    ), newest AS (
        SELECT DISTINCT ON (subject,variant,cut) subject,variant,cut,id,retain_until,sequence,durable_seen_at
        FROM candidates
        WHERE retain_until>GREATEST(observed,cut) AND (ends IS NULL OR cut<=ends)
        ORDER BY subject,variant,cut,durable_seen_at DESC,sequence DESC
    ), queued AS (
        INSERT INTO calculation_work AS work(kind,subject,variant,market_cut,source_id,retain_until,available_at,
                                             source_available_at,source_order)
        SELECT lane,subject,variant,cut,id,retain_until,GREATEST(observed,cut),durable_seen_at,sequence
        FROM newest ORDER BY subject,variant,cut
        ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE
            SET source_id=EXCLUDED.source_id,retain_until=EXCLUDED.retain_until,
                generation=work.generation+1,generation_seen_at=EXCLUDED.generation_seen_at,
                source_available_at=EXCLUDED.source_available_at,source_order=EXCLUDED.source_order,
                first_claimed_at=NULL,attempts=0,terminal=NULL,available_at=EXCLUDED.available_at
            WHERE work.source_id<>EXCLUDED.source_id AND (work.source_available_at IS NULL OR
                (work.source_available_at,work.source_order)<(EXCLUDED.source_available_at,EXCLUDED.source_order))
        RETURNING source_id
    )
    UPDATE market_outbox x
    SET live_calculation_checked=x.live_calculation_checked OR lane='LIVE',
        price_calculation_checked=x.price_calculation_checked OR lane='PRICE'
    FROM pending p WHERE x.sequence=p.sequence;
    GET DIAGNOSTICS checked=ROW_COUNT;
    RETURN checked;
END $$;

-- Historical dispatch has one path. The bounded worker can merge every dirty range
-- before advancing the durable source checkpoint.
DROP TRIGGER calculation_history_witness ON history_result;

CREATE TABLE calculation_work_outcome (
    kind text NOT NULL,
    subject uuid NOT NULL,
    variant text NOT NULL,
    market_cut timestamptz(6) NOT NULL,
    source_id uuid NOT NULL,
    generation bigint NOT NULL,
    disposition text NOT NULL CHECK (disposition IN
        ('COMPLETED','SUPERSEDED','EXPIRED','UNQUALIFIED_SOURCE','ATTEMPTS_EXHAUSTED')),
    repaired_count bigint NOT NULL,
    source_available_at timestamptz(6),
    generation_seen_at timestamptz(6) NOT NULL,
    first_claimed_at timestamptz(6),
    unavailable_count bigint NOT NULL,
    recorded_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(kind,subject,variant,market_cut,source_id,generation)
);

CREATE FUNCTION record_calculation_work_transition() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.source_id<>NEW.source_id THEN
        INSERT INTO calculation_work_outcome(kind,subject,variant,market_cut,source_id,generation,disposition,
            repaired_count,unavailable_count,source_available_at,generation_seen_at,first_claimed_at)
        VALUES (OLD.kind,OLD.subject,OLD.variant,OLD.market_cut,OLD.source_id,OLD.generation,'SUPERSEDED',
            OLD.repaired_count,OLD.unavailable_count,OLD.source_available_at,OLD.generation_seen_at,OLD.first_claimed_at) ON CONFLICT DO NOTHING;
    ELSIF NEW.terminal IS NOT NULL AND NEW.terminal IS DISTINCT FROM OLD.terminal THEN
        INSERT INTO calculation_work_outcome(kind,subject,variant,market_cut,source_id,generation,disposition,
            repaired_count,unavailable_count,source_available_at,generation_seen_at,first_claimed_at)
        VALUES (NEW.kind,NEW.subject,NEW.variant,NEW.market_cut,NEW.source_id,NEW.generation,NEW.terminal,
            NEW.repaired_count,NEW.unavailable_count,NEW.source_available_at,NEW.generation_seen_at,NEW.first_claimed_at) ON CONFLICT DO NOTHING;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER calculation_work_transition AFTER UPDATE OF source_id,terminal ON calculation_work
FOR EACH ROW WHEN (OLD.source_id IS DISTINCT FROM NEW.source_id OR OLD.terminal IS DISTINCT FROM NEW.terminal)
EXECUTE FUNCTION record_calculation_work_transition();
