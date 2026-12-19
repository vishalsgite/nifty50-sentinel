-- Partition a live root from its subsequent repair without changing its work key or source generation.
ALTER TABLE calculation_work
    ADD COLUMN background_generation bigint,
    ADD COLUMN background_grant_id uuid,
    ADD COLUMN repair_grant_id uuid;
ALTER TABLE calculation_revision
    ADD COLUMN dispatch_grant_id uuid,
    ADD COLUMN publication_abandoned_at timestamptz(6),
    ADD CHECK (publication_abandoned_at IS NULL OR (dispatch_kind IS NOT NULL AND known_at IS NULL));
-- A successor may replace an unpublished abandoned branch. The old payload and link are retained.
ALTER TABLE calculation_revision DROP CONSTRAINT calculation_revision_predecessor_key;
CREATE UNIQUE INDEX calculation_predecessor_publishing ON calculation_revision(predecessor)
    WHERE publication_abandoned_at IS NULL;
ALTER TABLE calculation_revision ADD COLUMN persisted_at timestamptz(6);
ALTER TABLE calculation_revision ALTER COLUMN persisted_at SET DEFAULT clock_timestamp();

-- NULL plus a V12 checked flag denotes a legacy source whose exact disposition was not recorded.
ALTER TABLE market_outbox
    ADD COLUMN live_calculation_disposition text CHECK (live_calculation_disposition IN
        ('QUEUED','COALESCED','UNQUALIFIED','EXPIRED','SOURCE_UNAVAILABLE')),
    ADD COLUMN price_calculation_disposition text CHECK (price_calculation_disposition IN
        ('QUEUED','COALESCED','UNQUALIFIED','EXPIRED','SOURCE_UNAVAILABLE'));

CREATE OR REPLACE FUNCTION reconcile_witnessed_market(lane text,page_size integer) RETURNS integer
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
            (o.body#>>'{session,to}')::timestamptz AS ends,o.body#>>'{session,phase}' AS phase
        FROM pending p LEFT JOIN market_observation o ON o.received_at=p.received_at AND o.id=p.id
    ), candidates AS (
        SELECT w.listing AS subject,m.minutes::text AS variant,
            date_bin(make_interval(mins=>m.minutes),w.exchange_at,w.starts)+make_interval(mins=>m.minutes) AS cut,
            w.id,w.retain_until,w.sequence,w.ends,w.durable_seen_at
        FROM witnessed w CROSS JOIN (VALUES (1),(5),(15)) AS m(minutes) WHERE lane='LIVE' AND w.phase IN ('CONTINUOUS','SPECIAL_CONTINUOUS')
              AND w.exchange_at IS NOT NULL AND w.retain_until>observed
        UNION ALL
        SELECT w.issuer,w.listing::text,
            date_bin(make_interval(secs=>cadence),w.exchange_at,'2000-01-01T00:00:00Z'::timestamptz)
                +make_interval(secs=>cadence),
            w.id,w.retain_until,w.sequence,NULL,w.durable_seen_at
        FROM witnessed w WHERE lane='PRICE' AND w.phase IN ('CONTINUOUS','SPECIAL_CONTINUOUS')
              AND w.exchange_at IS NOT NULL AND w.retain_until>observed
    ), eligible AS MATERIALIZED (
        SELECT * FROM candidates WHERE retain_until>GREATEST(observed,cut) AND (ends IS NULL OR cut<=ends)
    ), newest AS (
        SELECT DISTINCT ON (subject,variant,cut) subject,variant,cut,id,retain_until,sequence,durable_seen_at
        FROM eligible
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
    ), disposition AS (
        SELECT w.sequence,CASE
            WHEN w.id IS NULL THEN 'SOURCE_UNAVAILABLE'
            WHEN w.retain_until<=observed THEN 'EXPIRED'
            WHEN EXISTS (SELECT 1 FROM queued q WHERE q.source_id=w.id) THEN 'QUEUED'
            WHEN EXISTS (SELECT 1 FROM eligible e WHERE e.id=w.id) THEN 'COALESCED'
            ELSE 'UNQUALIFIED' END AS state
        FROM witnessed w
    )
    UPDATE market_outbox x
    SET live_calculation_checked=x.live_calculation_checked OR lane='LIVE',
        price_calculation_checked=x.price_calculation_checked OR lane='PRICE',
        live_calculation_disposition=CASE WHEN lane='LIVE' THEN d.state ELSE x.live_calculation_disposition END,
        price_calculation_disposition=CASE WHEN lane='PRICE' THEN d.state ELSE x.price_calculation_disposition END
    FROM disposition d WHERE x.sequence=d.sequence;
    GET DIAGNOSTICS checked=ROW_COUNT;
    RETURN checked;
END $$;

DROP TRIGGER calculation_work_transition ON calculation_work;

CREATE OR REPLACE FUNCTION record_calculation_work_transition() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.generation IS DISTINCT FROM NEW.generation OR OLD.source_id IS DISTINCT FROM NEW.source_id THEN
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
CREATE TRIGGER calculation_work_transition AFTER UPDATE OF generation,source_id,terminal ON calculation_work
FOR EACH ROW WHEN (OLD.generation IS DISTINCT FROM NEW.generation
    OR OLD.source_id IS DISTINCT FROM NEW.source_id OR OLD.terminal IS DISTINCT FROM NEW.terminal)
EXECUTE FUNCTION record_calculation_work_transition();
