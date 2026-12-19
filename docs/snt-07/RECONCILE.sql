-- Package-specific independent identity oracle for three prints and two-second repricing.
-- Execute in the isolated schema after drain. Only aggregate mismatch counts leave SQL.
WITH packet AS (
    SELECT id, exchange_at, (body#>>'{session,from}')::timestamptz AS opened,
           (body#>>'{instrument,listingId}')::uuid AS listing,
           (body#>>'{instrument,issuerId}')::uuid AS issuer
    FROM market_observation WHERE scope='SYNTHETIC'
), grids AS (
    SELECT id, listing, exchange_at, minutes,
           opened + (floor(extract(epoch FROM exchange_at-opened)/(60*minutes))+1)*minutes*interval '1 minute' AS closes
    FROM packet CROSS JOIN (VALUES (1),(5),(15)) frames(minutes)
), expected AS (
    SELECT 'LIVE' AS kind, listing AS subject, minutes::text AS variant, closes AS market_cut, id AS source_id,
           CASE WHEN exchange_at=max(exchange_at) OVER(PARTITION BY listing,minutes,closes)
                THEN 'COMPLETED' ELSE 'SUPERSEDED' END AS disposition
    FROM grids
    UNION ALL
    SELECT 'PRICE', issuer, listing::text,
           to_timestamp(2*(floor(extract(epoch FROM exchange_at)/2)+1)),id,'COMPLETED' FROM packet
), repaired AS (
    SELECT e.* FROM expected e JOIN analytical_source_withdrawal w ON e.source_id=w.source_id
    WHERE w.source_kind='MARKET' AND w.available_at IS NOT NULL AND e.disposition='COMPLETED'
), obligations AS (
    SELECT * FROM expected UNION ALL SELECT * FROM repaired
), actual AS (
    SELECT kind,subject,variant,market_cut,source_id,disposition
    FROM calculation_work_outcome WHERE kind IN ('LIVE','PRICE')
), missing AS (
    SELECT * FROM obligations EXCEPT ALL SELECT * FROM actual
), unexpected AS (
    SELECT * FROM actual EXCEPT ALL SELECT * FROM obligations
), issuers AS (
    SELECT DISTINCT issuer FROM packet
), filings AS (
    SELECT subject FROM calculation_work_outcome WHERE kind='FINANCIAL' AND disposition='COMPLETED'
)
SELECT (SELECT count(*) FROM expected) AS initial, (SELECT count(*) FROM repaired) AS withdrawal,
       (SELECT count(*) FROM actual) AS actual, (SELECT count(*) FROM missing) AS missing,
       (SELECT count(*) FROM unexpected) AS unexpected,
       (SELECT count(*) FROM (SELECT * FROM issuers EXCEPT ALL SELECT * FROM filings) x) AS missing_issuer,
       (SELECT count(*) FROM (SELECT * FROM filings EXCEPT ALL SELECT * FROM issuers) x) AS extra_issuer;
