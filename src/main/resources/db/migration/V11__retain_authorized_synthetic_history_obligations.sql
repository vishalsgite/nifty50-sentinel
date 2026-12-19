-- Synthetic reference editions can be governed by the bounded fixture grant without a separate approval expiry.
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
        WHERE v.result_id=NEW.window_id AND e.scope='SYNTHETIC' AND (e.approved_until IS NULL OR e.approved_until>observed)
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
