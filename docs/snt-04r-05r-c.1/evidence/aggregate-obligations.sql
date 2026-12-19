WITH archive AS (
    SELECT kind,disposition,count(*) AS events,count(DISTINCT (subject,variant,market_cut)) AS obligations
    FROM :"fixture_schema".calculation_work_outcome GROUP BY kind,disposition
), pending AS (
    SELECT kind,CASE WHEN terminal IS NOT NULL THEN 'TERMINAL_RETAINED'
        WHEN retain_until<=clock_timestamp() THEN 'RETENTION_EXPIRED'
        WHEN lease_until>clock_timestamp() THEN 'LEASED'
        WHEN available_at>clock_timestamp() THEN 'FUTURE' ELSE 'READY' END AS disposition,count(*) AS events
    FROM :"fixture_schema".calculation_work GROUP BY kind,disposition
), witnesses AS (
    SELECT 'LIVE' AS kind,count(*) FILTER (WHERE live_calculation_checked) AS checked,count(*) AS total
    FROM :"fixture_schema".market_outbox WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL
    UNION ALL
    SELECT 'PRICE',count(*) FILTER (WHERE price_calculation_checked),count(*)
    FROM :"fixture_schema".market_outbox WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL
)
SELECT 'archive' AS category,kind,disposition,events,obligations FROM archive
UNION ALL
SELECT 'pending',kind,disposition,events,events FROM pending
UNION ALL
SELECT 'sources',kind,'CHECKED_AND_WITNESSED',checked,total FROM witnesses
ORDER BY category,kind,disposition;

SELECT 'latency',kind,count(*),
    round(percentile_cont(0.50) WITHIN GROUP
        (ORDER BY extract(epoch FROM first_claimed_at-greatest(market_cut,generation_seen_at))*1000)::numeric,3),
    round(percentile_cont(0.99) WITHIN GROUP
        (ORDER BY extract(epoch FROM first_claimed_at-greatest(market_cut,generation_seen_at))*1000)::numeric,3),
    round(percentile_cont(0.50) WITHIN GROUP
        (ORDER BY extract(epoch FROM recorded_at-first_claimed_at)*1000)::numeric,3),
    round(percentile_cont(0.99) WITHIN GROUP
        (ORDER BY extract(epoch FROM recorded_at-first_claimed_at)*1000)::numeric,3)
FROM :"fixture_schema".calculation_work_outcome
WHERE disposition='COMPLETED' AND first_claimed_at IS NOT NULL
GROUP BY kind ORDER BY kind;
