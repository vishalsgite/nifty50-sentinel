CREATE TABLE calculation_dispatch_grant (
    kind text PRIMARY KEY CHECK (kind IN ('LIVE','HISTORY','FINANCIAL','PRICE')),
    until_at timestamptz(6) NOT NULL,
    cadence_seconds integer NOT NULL CHECK (cadence_seconds BETWEEN 1 AND 300)
);

CREATE TABLE calculation_work (
    kind text NOT NULL CHECK (kind IN ('LIVE','HISTORY','FINANCIAL','PRICE')),
    subject uuid NOT NULL,
    variant text NOT NULL,
    market_cut timestamptz(6) NOT NULL,
    source_id uuid NOT NULL,
    retain_until timestamptz(6) NOT NULL,
    available_at timestamptz(6) NOT NULL,
    generation bigint NOT NULL DEFAULT 1,
    attempts integer NOT NULL DEFAULT 0,
    fence uuid,
    lease_until timestamptz(6),
    terminal text,
    CHECK ((fence IS NULL) = (lease_until IS NULL)),
    PRIMARY KEY (kind,subject,variant,market_cut)
);
CREATE INDEX calculation_work_ready ON calculation_work(kind,available_at,market_cut) WHERE terminal IS NULL;
CREATE INDEX calculation_work_retention ON calculation_work(retain_until);

CREATE FUNCTION enqueue_fixture_calculation(
    job_kind text, job_subject uuid, job_variant text, job_cut timestamptz,
    job_source uuid, job_until timestamptz
) RETURNS void LANGUAGE sql SET search_path FROM CURRENT AS $$
    INSERT INTO calculation_work(kind,subject,variant,market_cut,source_id,retain_until,available_at)
    SELECT job_kind,job_subject,job_variant,job_cut,job_source,job_until,GREATEST(job_cut,clock_timestamp())
    FROM calculation_dispatch_grant
    WHERE kind=job_kind AND until_at>clock_timestamp() AND job_until>GREATEST(job_cut,clock_timestamp())
    ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE
        SET source_id=EXCLUDED.source_id, retain_until=GREATEST(calculation_work.retain_until,EXCLUDED.retain_until),
            generation=calculation_work.generation+1,attempts=0,terminal=NULL,
            available_at=EXCLUDED.available_at
        WHERE calculation_work.source_id <> EXCLUDED.source_id
$$;

CREATE FUNCTION dispatch_witnessed_market() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    row_data record;
    cadence integer;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM calculation_dispatch_grant
                   WHERE kind IN ('LIVE','PRICE') AND until_at>clock_timestamp()) THEN RETURN NULL; END IF;
    FOR row_data IN
        SELECT DISTINCT ON (o.security_id,b.minutes,b.bucket)
               o.id, o.retain_until, o.body, b.minutes, b.bucket
        FROM new_outbox n JOIN old_outbox prior ON prior.sequence=n.sequence
        JOIN market_observation o ON o.received_at=n.received_at AND o.id=n.id
        CROSS JOIN LATERAL (
            SELECT minutes,date_bin(make_interval(mins=>minutes),o.exchange_at,
                                     (o.body#>>'{session,from}')::timestamptz) AS bucket
            FROM (VALUES (1),(5),(15)) AS periods(minutes)
        ) b
        WHERE prior.durable_seen_at IS NULL AND n.durable_seen_at IS NOT NULL AND n.scope='SYNTHETIC'
          AND o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS') AND o.exchange_at IS NOT NULL
          AND EXISTS (SELECT 1 FROM calculation_dispatch_grant WHERE kind='LIVE' AND until_at>clock_timestamp())
        ORDER BY o.security_id,b.minutes,b.bucket,n.sequence DESC
    LOOP
        IF row_data.bucket+make_interval(mins=>row_data.minutes)<=(row_data.body#>>'{session,to}')::timestamptz THEN
            PERFORM enqueue_fixture_calculation('LIVE',(row_data.body#>>'{instrument,listingId}')::uuid,
                row_data.minutes::text,row_data.bucket+make_interval(mins=>row_data.minutes),row_data.id,row_data.retain_until);
        END IF;
    END LOOP;
    SELECT cadence_seconds INTO cadence FROM calculation_dispatch_grant WHERE kind='PRICE' AND until_at>clock_timestamp();
    IF cadence IS NOT NULL THEN
        FOR row_data IN
            SELECT DISTINCT ON (o.security_id,bucket) o.id,o.retain_until,o.body,
                   date_bin(make_interval(secs=>cadence),o.exchange_at,'2000-01-01T00:00:00Z'::timestamptz)
                       +make_interval(secs=>cadence) AS bucket
            FROM new_outbox n JOIN old_outbox prior ON prior.sequence=n.sequence
            JOIN market_observation o ON o.received_at=n.received_at AND o.id=n.id
            WHERE prior.durable_seen_at IS NULL AND n.durable_seen_at IS NOT NULL AND n.scope='SYNTHETIC'
              AND o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS') AND o.exchange_at IS NOT NULL
            ORDER BY o.security_id,bucket,n.sequence DESC
        LOOP
            PERFORM enqueue_fixture_calculation('PRICE',(row_data.body#>>'{instrument,issuerId}')::uuid,
                row_data.body#>>'{instrument,listingId}',row_data.bucket,row_data.id,row_data.retain_until);
        END LOOP;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER calculation_market_witness AFTER UPDATE ON market_outbox
REFERENCING OLD TABLE AS old_outbox NEW TABLE AS new_outbox
FOR EACH STATEMENT EXECUTE FUNCTION dispatch_witnessed_market();

CREATE FUNCTION dispatch_witnessed_history() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    row_data record;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM calculation_dispatch_grant WHERE kind='HISTORY' AND until_at>clock_timestamp())
        OR NEW.disposition<>'COMPLETE' THEN RETURN NEW; END IF;
    FOR row_data IN
        SELECT listing_id,candle_interval,max(bucket_to) AS cut
        FROM history_revision v JOIN reference_edition e ON e.id=v.reference_edition
        WHERE v.result_id=NEW.window_id AND e.scope='SYNTHETIC' AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
        GROUP BY listing_id,candle_interval
    LOOP
        PERFORM enqueue_fixture_calculation('HISTORY',row_data.listing_id,row_data.candle_interval,
                                            row_data.cut,NEW.window_id,NEW.retain_until);
    END LOOP;
    RETURN NEW;
END $$;
CREATE TRIGGER calculation_history_witness AFTER UPDATE OF witnessed_at ON history_result
FOR EACH ROW WHEN (OLD.witnessed_at IS NULL AND NEW.witnessed_at IS NOT NULL)
EXECUTE FUNCTION dispatch_witnessed_history();

CREATE FUNCTION dispatch_financial_filing() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    -- Intake and its work obligation commit together. The worker witnesses the filing separately.
    IF NEW.source LIKE 'synthetic-%' AND NEW.available_upper IS NOT NULL THEN
        PERFORM enqueue_fixture_calculation('FINANCIAL',NEW.issuer,NEW.series_key,NEW.available_upper,NEW.id,NEW.retain_until);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER calculation_financial_intake AFTER INSERT ON financial_filing
FOR EACH ROW EXECUTE FUNCTION dispatch_financial_filing();
