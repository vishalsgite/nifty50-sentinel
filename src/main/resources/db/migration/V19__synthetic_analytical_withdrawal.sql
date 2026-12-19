CREATE TABLE analytical_source_withdrawal (
    source_kind text NOT NULL CHECK (source_kind IN ('MARKET','HISTORY')),
    source_id uuid NOT NULL,
    witnessed_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    retain_until timestamptz(6) NOT NULL,
    PRIMARY KEY(source_kind,source_id),
    CHECK (witnessed_at<retain_until)
);
CREATE TABLE analytical_withdrawal_outcome (
    source_kind text NOT NULL,
    source_id uuid NOT NULL,
    lane text NOT NULL CHECK (lane IN ('LIVE','PRICE','HISTORY')),
    disposition text NOT NULL CHECK (disposition IN ('QUEUED','COALESCED','EXPIRED','UNQUALIFIED')),
    recorded_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(source_kind,source_id,lane),
    FOREIGN KEY(source_kind,source_id) REFERENCES analytical_source_withdrawal(source_kind,source_id)
);

CREATE FUNCTION reconcile_analytical_withdrawal(lane_name text) RETURNS integer
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    observed timestamptz := clock_timestamp();
    cadence integer;
    checked integer;
BEGIN
    IF lane_name NOT IN ('LIVE','PRICE','HISTORY') THEN
        RAISE EXCEPTION 'Invalid analytical withdrawal lane';
    END IF;
    SELECT cadence_seconds INTO cadence FROM calculation_dispatch_grant
    WHERE kind=lane_name AND until_at>observed FOR SHARE;
    IF cadence IS NULL THEN RETURN 0; END IF;

    WITH pending AS MATERIALIZED (
        SELECT w.* FROM analytical_source_withdrawal w
        WHERE w.source_kind=CASE WHEN lane_name='HISTORY' THEN 'HISTORY' ELSE 'MARKET' END
          AND NOT EXISTS (SELECT 1 FROM analytical_withdrawal_outcome prior
            WHERE prior.source_kind=w.source_kind AND prior.source_id=w.source_id AND prior.lane=lane_name)
        ORDER BY w.witnessed_at,w.source_id LIMIT 32 FOR UPDATE SKIP LOCKED
    ), market AS MATERIALIZED (
        SELECT w.source_id,w.retain_until,o.exchange_at,(o.body#>>'{instrument,listingId}')::uuid AS listing,
            (o.body#>>'{instrument,issuerId}')::uuid AS issuer,(o.body#>>'{session,from}')::timestamptz AS starts,
            (o.body#>>'{session,to}')::timestamptz AS ends
        FROM pending w JOIN market_outbox x ON x.id=w.source_id
        JOIN market_observation o ON o.id=x.id AND o.received_at=x.received_at
        WHERE w.source_kind='MARKET' AND w.retain_until>observed AND o.scope='SYNTHETIC'
          AND x.durable_seen_at IS NOT NULL AND o.exchange_at IS NOT NULL
          AND o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS')
    ), candidates AS MATERIALIZED (
        SELECT listing AS subject,m.minutes::text AS variant,
            date_bin(make_interval(mins=>m.minutes),exchange_at,starts)+make_interval(mins=>m.minutes) AS cut,
            source_id,retain_until,ends,NULL::timestamptz AS dirty_from
        FROM market CROSS JOIN (VALUES (1),(5),(15)) AS m(minutes) WHERE lane_name='LIVE'
        UNION ALL
        SELECT issuer,listing::text,
            date_bin(make_interval(secs=>cadence),exchange_at,'2000-01-01T00:00:00Z'::timestamptz)
                +make_interval(secs=>cadence),source_id,retain_until,NULL,NULL
        FROM market WHERE lane_name='PRICE'
        UNION ALL
        SELECT v.listing_id,v.candle_interval,max(v.bucket_to),w.source_id,w.retain_until,NULL,min(v.bucket_to)
        FROM pending w JOIN history_revision v ON v.result_id=w.source_id
        WHERE lane_name='HISTORY' AND w.retain_until>observed AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
        GROUP BY v.listing_id,v.candle_interval,w.source_id,w.retain_until
    ), eligible AS MATERIALIZED (
        SELECT * FROM candidates WHERE retain_until>cut AND (ends IS NULL OR cut<=ends)
    ), selected AS (
        SELECT DISTINCT ON (subject,variant,cut) subject,variant,cut,source_id,retain_until,
            min(dirty_from) OVER (PARTITION BY subject,variant,cut) AS dirty_from
        FROM eligible ORDER BY subject,variant,cut,source_id
    ), queued AS (
        INSERT INTO calculation_work AS work(kind,subject,variant,market_cut,source_id,retain_until,available_at,
            source_available_at,dirty_from)
        SELECT lane_name,subject,variant,cut,source_id,retain_until,GREATEST(cut,observed),observed,dirty_from
        FROM selected ORDER BY subject,variant,cut
        ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE SET generation=work.generation+1,
            generation_seen_at=observed,first_claimed_at=NULL,attempts=0,terminal=NULL,
            retain_until=GREATEST(work.retain_until,EXCLUDED.retain_until),
            available_at=EXCLUDED.available_at,dirty_from=LEAST(work.dirty_from,EXCLUDED.dirty_from)
        RETURNING subject,variant,market_cut
    )
    INSERT INTO analytical_withdrawal_outcome(source_kind,source_id,lane,disposition)
    SELECT p.source_kind,p.source_id,lane_name,
        CASE WHEN p.retain_until<=observed THEN 'EXPIRED'
             WHEN EXISTS(SELECT 1 FROM selected s JOIN queued q
                 ON (q.subject,q.variant,q.market_cut)=(s.subject,s.variant,s.cut) WHERE s.source_id=p.source_id)
                 THEN 'QUEUED'
             WHEN EXISTS(SELECT 1 FROM eligible e WHERE e.source_id=p.source_id) THEN 'COALESCED'
             ELSE 'UNQUALIFIED' END
    FROM pending p;
    GET DIAGNOSTICS checked=ROW_COUNT;
    RETURN checked;
END $$;

CREATE INDEX analytical_withdrawal_visibility ON analytical_source_withdrawal(witnessed_at,source_kind,source_id);

CREATE FUNCTION analytical_evidence_withdrawn(refs jsonb, admitted_before timestamptz, evaluated_before timestamptz)
RETURNS boolean LANGUAGE sql STABLE SET search_path FROM CURRENT AS $$
    SELECT EXISTS (
        SELECT 1 FROM analytical_source_withdrawal w
        WHERE w.witnessed_at>=admitted_before AND w.witnessed_at<evaluated_before AND (
            (w.source_kind='HISTORY' AND EXISTS (
                SELECT 1 FROM history_revision v WHERE v.result_id=w.source_id
                    AND refs @> jsonb_build_array(v.id::text)))
            OR (w.source_kind='MARKET' AND (
                refs @> jsonb_build_array(w.source_id::text)
                OR refs @> jsonb_build_array('observation/'||w.source_id::text)
                OR EXISTS (
                    SELECT 1 FROM market_outbox x JOIN market_observation o ON o.id=x.id AND o.received_at=x.received_at
                    JOIN market_candle_revision c ON c.scope='SYNTHETIC' AND c.security_id=o.security_id
                        AND c.bucket_from<=o.exchange_at AND c.bucket_from>o.exchange_at-interval '15 minutes'
                    WHERE x.id=w.source_id AND c.body->'inputs' @> jsonb_build_array(w.source_id::text)
                    AND EXISTS (SELECT 1 FROM jsonb_array_elements_text(refs) AS input(ref)
                        WHERE split_part(ref,'/',1)='live' AND split_part(ref,'/',2)='SYNTHETIC'
                            AND split_part(ref,'/',4)=c.security_id::text
                            AND split_part(ref,'/',6)=CASE c.minutes WHEN 1 THEN 'MINUTE'
                                WHEN 5 THEN 'FIVE_MINUTES' WHEN 15 THEN 'FIFTEEN_MINUTES' END
                            AND split_part(ref,'/',8)=c.revision::text
                            AND CASE WHEN split_part(ref,'/',7) ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,6})?Z$'
                                THEN split_part(ref,'/',7)::timestamptz=c.bucket_from ELSE false END)
                )))
        )
    )
$$;
