ALTER TABLE calculation_revision ADD COLUMN invalidated_at timestamptz(6);


ALTER TABLE calculation_work
    ADD COLUMN generation_seen_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    ADD COLUMN repair_generation bigint,
    ADD COLUMN repair_before timestamptz(6),
    ADD COLUMN repair_market timestamptz(6),
    ADD COLUMN repair_variant text,
    ADD COLUMN repaired_count bigint NOT NULL DEFAULT 0,
    ADD COLUMN unavailable_count bigint NOT NULL DEFAULT 0,
    ADD CHECK ((repair_market IS NULL) = (repair_variant IS NULL)),
    ADD CHECK ((repair_generation IS NULL) = (repair_before IS NULL));

CREATE INDEX calculation_repair_order ON calculation_revision(family,subject,market_cut,variant,known_at);
CREATE INDEX calculation_financial_repair_order ON calculation_revision
    (subject,(payload #> '{query,context}'),market_cut,variant,known_at)
    WHERE family='fundamental' AND payload IS NOT NULL;

CREATE OR REPLACE FUNCTION enqueue_fixture_calculation(
    job_kind text, job_subject uuid, job_variant text, job_cut timestamptz,
    job_source uuid, job_until timestamptz
) RETURNS void LANGUAGE sql SET search_path FROM CURRENT AS $$
    INSERT INTO calculation_work(kind,subject,variant,market_cut,source_id,retain_until,available_at)
    SELECT job_kind,job_subject,job_variant,job_cut,job_source,job_until,GREATEST(job_cut,clock_timestamp())
    FROM calculation_dispatch_grant
    WHERE kind=job_kind AND until_at>clock_timestamp() AND job_until>GREATEST(job_cut,clock_timestamp())
    ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE
        SET source_id=EXCLUDED.source_id,retain_until=EXCLUDED.retain_until,
            generation=calculation_work.generation+1,generation_seen_at=EXCLUDED.generation_seen_at,
            attempts=0,terminal=NULL,available_at=EXCLUDED.available_at
        WHERE calculation_work.source_id <> EXCLUDED.source_id
$$;

-- Mark the source row in the same transaction that creates its calculation obligation.
ALTER TABLE financial_filing ADD COLUMN calculation_enqueued_at timestamptz(6);
CREATE INDEX financial_filing_unenqueued ON financial_filing(source,known_at,id)
    WHERE calculation_enqueued_at IS NULL AND known_at IS NOT NULL AND available_upper IS NOT NULL;

CREATE OR REPLACE FUNCTION dispatch_financial_filing() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    observed timestamptz := clock_timestamp();
BEGIN
    IF NEW.source LIKE 'synthetic-%' AND NEW.available_upper IS NOT NULL
        AND NEW.retain_until>GREATEST(observed,NEW.available_upper)
        AND EXISTS (SELECT 1 FROM calculation_dispatch_grant WHERE kind='FINANCIAL' AND until_at>observed) THEN
        PERFORM enqueue_fixture_calculation('FINANCIAL',NEW.issuer,NEW.series_key,NEW.available_upper,NEW.id,NEW.retain_until);
        IF EXISTS (SELECT 1 FROM calculation_work WHERE kind='FINANCIAL' AND subject=NEW.issuer
                   AND variant=NEW.series_key AND market_cut=NEW.available_upper AND source_id=NEW.id) THEN
            NEW.calculation_enqueued_at=observed;
        END IF;
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER calculation_financial_intake ON financial_filing;
CREATE TRIGGER calculation_financial_intake BEFORE INSERT ON financial_filing
FOR EACH ROW EXECUTE FUNCTION dispatch_financial_filing();

ALTER TABLE history_result ADD COLUMN calculation_enqueued_at timestamptz(6);
CREATE INDEX history_result_unenqueued ON history_result(witnessed_at,window_id)
    WHERE calculation_enqueued_at IS NULL AND witnessed_at IS NOT NULL AND disposition='COMPLETE';

CREATE OR REPLACE FUNCTION dispatch_witnessed_history() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    row_data record;
    total integer := 0;
    scheduled integer := 0;
    observed timestamptz := clock_timestamp();
BEGIN
    IF NOT EXISTS (SELECT 1 FROM calculation_dispatch_grant WHERE kind='HISTORY' AND until_at>observed)
        OR NEW.disposition<>'COMPLETE' THEN RETURN NEW; END IF;
    FOR row_data IN
        SELECT v.listing_id,v.candle_interval,max(v.bucket_to) AS cut
        FROM history_revision v JOIN reference_edition e ON e.id=v.reference_edition
        WHERE v.result_id=NEW.window_id AND e.scope='SYNTHETIC' AND e.approved_until>observed
          AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
        GROUP BY v.listing_id,v.candle_interval
    LOOP
        total := total+1;
        PERFORM enqueue_fixture_calculation('HISTORY',row_data.listing_id,row_data.candle_interval,
                                            row_data.cut,NEW.window_id,NEW.retain_until);
        IF EXISTS (SELECT 1 FROM calculation_work WHERE kind='HISTORY' AND subject=row_data.listing_id
                   AND variant=row_data.candle_interval AND market_cut=row_data.cut AND source_id=NEW.window_id) THEN
            scheduled := scheduled+1;
        END IF;
    END LOOP;
    IF total>0 AND total=scheduled THEN
        NEW.calculation_enqueued_at=observed;
    END IF;
    RETURN NEW;
END $$;
DROP TRIGGER calculation_history_witness ON history_result;
CREATE TRIGGER calculation_history_witness BEFORE UPDATE OF witnessed_at ON history_result
FOR EACH ROW WHEN (OLD.witnessed_at IS NULL AND NEW.witnessed_at IS NOT NULL)
EXECUTE FUNCTION dispatch_witnessed_history();
