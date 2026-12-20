CREATE TABLE prospective_forecast_input (
    id text PRIMARY KEY REFERENCES forecast_authority(id),
    model_id text NOT NULL REFERENCES forecast_authority(id),
    decision timestamptz NOT NULL,
    reference_edition uuid NOT NULL REFERENCES reference_edition(id),
    benchmark_source text NOT NULL,
    cash_ids uuid[] NOT NULL CHECK (cardinality(cash_ids)<=4450),
    index_ids uuid[] NOT NULL CHECK (cardinality(index_ids)<=7),
    body text CHECK (octet_length(body)<=4194304),
    proof jsonb,
    CHECK ((body IS NULL) = (proof IS NULL)),
    UNIQUE (model_id,decision)
);

CREATE FUNCTION protect_prospective_input() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF (to_jsonb(OLD)-'body'-'proof') IS DISTINCT FROM (to_jsonb(NEW)-'body'-'proof')
        OR OLD.body IS NULL OR NEW.body IS NOT NULL OR NEW.proof IS NOT NULL
        OR NOT EXISTS (SELECT 1 FROM forecast_authority WHERE id=OLD.id AND expires_at<=clock_timestamp()) THEN
        RAISE EXCEPTION 'Prospective input is immutable until expiry';
    END IF;
    RETURN NEW;
END
$$;
CREATE TRIGGER prospective_input_immutable BEFORE UPDATE ON prospective_forecast_input
    FOR EACH ROW EXECUTE FUNCTION protect_prospective_input();

-- Existing fixture/replay grants have no entry here and retain their previous semantics.
CREATE FUNCTION prospective_sources_current(cut text) RETURNS boolean
LANGUAGE sql STABLE SET search_path FROM CURRENT AS $$
 SELECT NOT EXISTS (
    SELECT 1 FROM prospective_forecast_input p
    WHERE p.id=cut AND (
        p.body IS NULL
        OR p.reference_edition IS DISTINCT FROM (
            SELECT id FROM reference_edition r WHERE r.scope='SYNTHETIC' AND r.index_id='NIFTY_50'
            AND r.known_at<statement_timestamp() ORDER BY r.known_at DESC,r.generation DESC LIMIT 1)
        OR EXISTS (SELECT 1 FROM reference_import i JOIN reference_import_transition t ON t.import_id=i.id
            WHERE i.edition_id=p.reference_edition AND i.outcome='SOURCE_VERSION_CONFLICT'
            AND t.stage='REJECTED' AND t.occurred_at<statement_timestamp())
        OR EXISTS (SELECT 1 FROM analytical_source_withdrawal w
            WHERE w.source_kind='MARKET' AND w.source_id=ANY(p.cash_ids)
            AND w.available_at<statement_timestamp())
        OR EXISTS (SELECT 1 FROM technical_benchmark_observation original
            JOIN technical_benchmark_observation replaced
              ON (replaced.source,replaced.authority,replaced.index_id,replaced.calendar_sha256,
                  replaced.candle_interval,replaced.market_at) =
                 (original.source,original.authority,original.index_id,original.calendar_sha256,
                  original.candle_interval,original.market_at)
            WHERE original.id=ANY(p.index_ids) AND replaced.revision>original.revision
              AND replaced.witnessed_at<statement_timestamp())
    )
 )
$$;

CREATE FUNCTION prospective_target_open(cut text, horizon text) RETURNS boolean
LANGUAGE sql VOLATILE SET search_path FROM CURRENT AS $$
 SELECT NOT EXISTS (
    SELECT 1 FROM prospective_forecast_input p JOIN forecast_authority a ON a.id=p.id
    WHERE p.id=cut AND clock_timestamp()>=CASE WHEN horizon='REMAINING_SESSION'
        THEN timestamptz 'epoch' + (a.registration->>'sessionEnd')::bigint * interval '1 microsecond'
        ELSE p.decision + substring(horizon FROM 2)::int * interval '1 minute' END
 )
$$;
