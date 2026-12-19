WITH samples AS (
  SELECT 'candle_from_latest_input_witness' kind, extract(epoch FROM c.recorded_at-p.witness)*1000 AS ms
    FROM :"fixture_schema".market_candle_revision c
    CROSS JOIN LATERAL (
      SELECT max(w.durable_seen_at) witness FROM jsonb_array_elements_text(c.body->'inputs') i(value)
      JOIN :"fixture_schema".market_outbox w ON w.id=i.value::uuid
    ) p WHERE p.witness IS NOT NULL
  UNION ALL
  SELECT 'technical_from_frozen_input_cut',extract(epoch FROM known_at-input_cut)*1000
    FROM :"fixture_schema".calculation_revision WHERE family='technical' AND known_at IS NOT NULL
  UNION ALL
  SELECT 'book_from_observation_witness',extract(epoch FROM r.known_at-w.durable_seen_at)*1000
    FROM :"fixture_schema".calculation_revision r JOIN :"fixture_schema".market_outbox w ON w.id=(r.payload#>>'{snapshot,observationId}')::uuid
    WHERE r.known_at IS NOT NULL AND r.payload#>>'{snapshot,bookQuality}' IN ('FULL','SHALLOW')
  UNION ALL
  SELECT 'financial_filing_from_receipt',extract(epoch FROM known_at-received_at)*1000
    FROM :"fixture_schema".financial_filing WHERE known_at IS NOT NULL
  UNION ALL
  SELECT 'dynamic_valuation_from_price_witness',extract(epoch FROM r.known_at-w.durable_seen_at)*1000
    FROM :"fixture_schema".calculation_revision r JOIN :"fixture_schema".market_outbox w ON w.id=(r.payload#>>'{result,price,revision}')::uuid
    WHERE r.known_at IS NOT NULL AND EXISTS (
      SELECT 1 FROM jsonb_array_elements(r.payload#>'{result,values}') x
      WHERE x#>>'{definition,key}'='market_cap' AND x->>'value' IS NOT NULL)
  UNION ALL
  SELECT 'technical_all50_from_first_input_cut',extract(epoch FROM max(known_at)-min(input_cut))*1000
    FROM (
      SELECT DISTINCT ON (market_cut,variant,subject) market_cut,variant,subject,known_at,input_cut
      FROM :"fixture_schema".calculation_revision WHERE family='technical' AND known_at IS NOT NULL
      ORDER BY market_cut,variant,subject,known_at
    ) first_output GROUP BY market_cut,variant HAVING count(*)=50
  UNION ALL
  SELECT 'correction_from_frozen_input_cut',extract(epoch FROM known_at-input_cut)*1000
    FROM :"fixture_schema".calculation_revision WHERE predecessor IS NOT NULL AND known_at IS NOT NULL
)
SELECT kind,count(*),
  round(percentile_cont(.50) WITHIN GROUP (ORDER BY ms)::numeric,3),
  round(percentile_cont(.95) WITHIN GROUP (ORDER BY ms)::numeric,3),
  round(percentile_cont(.99) WITHIN GROUP (ORDER BY ms)::numeric,3),
  round(max(ms)::numeric,3)
FROM samples WHERE ms>=0 GROUP BY kind ORDER BY kind;
