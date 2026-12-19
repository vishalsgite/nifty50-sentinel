
-- Preserve the same transition-table input, grant guards, and latest source per logical bucket.
-- A single bounded witness statement now writes the coalesced work set in key order.
CREATE OR REPLACE FUNCTION dispatch_witnessed_market() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    observed timestamptz := clock_timestamp();
BEGIN
    IF NOT EXISTS (SELECT 1 FROM calculation_dispatch_grant
                   WHERE kind IN ('LIVE','PRICE') AND until_at>observed) THEN
        RETURN NULL;
    END IF;

    WITH grants AS MATERIALIZED (
        SELECT kind,cadence_seconds FROM calculation_dispatch_grant
        WHERE kind IN ('LIVE','PRICE') AND until_at>observed
    ), witnessed AS MATERIALIZED (
        SELECT n.sequence,o.id,o.retain_until,o.exchange_at,
            (o.body#>>'{instrument,listingId}')::uuid AS listing,
            (o.body#>>'{instrument,issuerId}')::uuid AS issuer,
            (o.body#>>'{session,from}')::timestamptz AS starts,
            (o.body#>>'{session,to}')::timestamptz AS ends
        FROM new_outbox n JOIN old_outbox p ON p.sequence=n.sequence
        JOIN market_observation o ON o.received_at=n.received_at AND o.id=n.id
        WHERE p.durable_seen_at IS NULL AND n.durable_seen_at IS NOT NULL AND n.scope='SYNTHETIC'
          AND o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS')
          AND o.exchange_at IS NOT NULL AND o.retain_until>observed
    ), candidates AS (
        SELECT g.kind,w.listing AS subject,m.minutes::text AS variant,
            date_bin(make_interval(mins=>m.minutes),w.exchange_at,w.starts)+make_interval(mins=>m.minutes) AS cut,
            w.id,w.retain_until,w.sequence,w.ends
        FROM witnessed w CROSS JOIN (VALUES (1),(5),(15)) AS m(minutes)
        JOIN grants g ON g.kind='LIVE'
        UNION ALL
        SELECT g.kind,w.issuer,w.listing::text,
            date_bin(make_interval(secs=>g.cadence_seconds),w.exchange_at,'2000-01-01T00:00:00Z'::timestamptz)
                +make_interval(secs=>g.cadence_seconds),
            w.id,w.retain_until,w.sequence,NULL
        FROM witnessed w JOIN grants g ON g.kind='PRICE'
    ), newest AS (
        SELECT DISTINCT ON (kind,subject,variant,cut) kind,subject,variant,cut,id,retain_until
        FROM candidates
        WHERE retain_until>GREATEST(observed,cut) AND (ends IS NULL OR cut<=ends)
        ORDER BY kind,subject,variant,cut,sequence DESC
    )
    INSERT INTO calculation_work AS existing(kind,subject,variant,market_cut,source_id,retain_until,available_at)
    SELECT kind,subject,variant,cut,id,retain_until,GREATEST(observed,cut)
    FROM newest ORDER BY kind,subject,variant,cut
    ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE
        SET source_id=EXCLUDED.source_id,retain_until=EXCLUDED.retain_until,
            generation=existing.generation+1,generation_seen_at=EXCLUDED.generation_seen_at,
            attempts=0,terminal=NULL,available_at=EXCLUDED.available_at
        WHERE existing.source_id<>EXCLUDED.source_id;
    RETURN NULL;
END $$;
