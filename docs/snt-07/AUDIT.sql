-- Use only with the isolated package schema first on search_path.
SELECT count(*) AS sources, count(durable_seen_at) AS witnessed,
       count(*) FILTER (WHERE live_calculation_checked) AS live_considered,
       count(*) FILTER (WHERE price_calculation_checked) AS price_considered
FROM market_outbox;

SELECT kind,disposition,count(*) AS generations,
       count(DISTINCT (subject,variant,market_cut)) AS distinct_targets,
       round(1000*extract(epoch FROM max(first_claimed_at-greatest(market_cut,generation_seen_at))),3) AS maximum_queue_ms
FROM calculation_work_outcome GROUP BY kind,disposition ORDER BY 1,2;

SELECT kind,count(*) AS remaining FROM calculation_work GROUP BY kind;
SELECT market_cut,count(DISTINCT (subject,variant)),max(known_at)
FROM calculation_revision WHERE family='technical' AND known_at IS NOT NULL GROUP BY market_cut ORDER BY market_cut;

SELECT market_cut,knowledge_cut,available_at,payload::jsonb#>'{coverage,dimensions}' AS dimensions
FROM company_fixture_revision ORDER BY knowledge_cut;

SELECT profile,market_cut,knowledge_cut,available_at,
       payload::jsonb#>>'{attribution,status}' AS tier_status,
       payload::jsonb#>>'{attribution,basket,available}' AS covered,
       payload::jsonb#>>'{attribution,basket,points}' AS attributed,
       payload::jsonb#>>'{attribution,intervalResidual}' AS residual,
       payload::jsonb#>>'{dependence,samples}' AS panel_size
FROM basket_fixture_revision ORDER BY knowledge_cut;
SELECT status,count(*) FROM gmie_fixture_request GROUP BY status;

-- Each target in the package was processed once before the market withdrawal.
SELECT o.kind, CASE WHEN o.kind='LIVE' THEN o.variant ELSE 'valuation' END AS scope,
       count(*) AS retained_completions, count(*) FILTER (WHERE o.recorded_at > w.available_at) AS repairs
FROM analytical_source_withdrawal w JOIN calculation_work_outcome o ON o.source_id=w.source_id
WHERE w.source_kind='MARKET' AND o.disposition='COMPLETED'
GROUP BY 1,2 ORDER BY 1,2;
