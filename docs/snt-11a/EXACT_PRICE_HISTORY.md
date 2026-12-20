# Exact cash and independent index price history

The synthetic operational qualification profile can inspect price history directly from the journal and the independently installed index source. The decision is a UTC minute boundary. For each effective cash listing and the independent index, the reader requires observations at decision time minus 302, 242, 182, 122, 62 and 2 seconds. Every observation must have a durable knowledge witness strictly before the decision. A more recent publication cannot amend the original input population. An earlier observation at a different grid point cannot fill a missing cell.

The private view carries the queried decision and the actual inspection time separately, with the approved reference edition, calendar checksum, effective continuous segment, exact roster, price basis, source revisions, availability clocks, retention and grants. The cash path uses the existing qualified journal join, verifies the actual trade time and continuous session, and checks corporate-action authority across the history interval. The independent index path uses the existing installed benchmark authority and revision heads. A bounded, repeatable read checks both the decision as-known population and its current admissibility. A superseded or withdrawn quote can suppress a historical diagnostic on a later request. This does not modify any earlier durable company or basket artifact.

The projection emits five fractional simple returns newest first. It initializes the exponentially weighted return from the oldest admitted return and applies weight 0.4 to each subsequent return. A missing grid point, mismatched rights or unavailable price suppresses the signal for that entity. Coverage remains independent of target horizon, financial evidence, GMIE context and basket attribution.

## Private inspection

The GET route /api/private/v1/operational-qualification/price-history?decision=<UTC minute> uses the existing private reader bearer. The isolated scheduler approval, loopback-only mode, a qualified calendar, and the optional default-disabled history switch are required. Requests outside the lookback or in the future return 400. An expired qualification returns 404, and an occupied read slot returns 429. The route reads existing storage without copying or extending the retention of source evidence.

The response supports source and numerical review. The current worker still requires a fully compatible registered cut, including the rest of the technical, sector and exposure feature population. Forecast and recipient authority are outside this inspection contract.

## Reproduction

Run the Java and Python suites in [Reproduction](REPRODUCTION.md). Use a freshly sealed application and an unused ignored output folder.

~~~powershell
$py='var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
& $py -m serving.price_history_qualification var/11a-install-review var/11a-price-history-review --jar target/nifty50-sentinel-0.1.0-SNAPSHOT.jar
~~~

The test uses the sealed entry points with a private fixture driver and loopback PostgreSQL and Kafka. It sends synthetic cash packets through the existing wire decoder and journals only actual receipt clocks. The registered independent benchmark is submitted using its fixture API. The existing offline Python history implementation independently evaluates the resulting qualified grids. The test compares decision eligibility, withdrawal, and after-restart readback separately from the numerical comparisons.

## Sealed qualification

The application and independent read-committed Kafka observer reconciled all 350 synthetic cash observation IDs against PostgreSQL. The first decision qualified all 50 cash listings and the independent index. A cash quote and index level with exact market timestamps arrived after the following decision. The view withheld those two histories and retained 49. The later cash withdrawal and independent index revision also produced exactly two explicit withholdings. Java restart reproduced the same protected view.

Across the three reads, the Python reference checked 894 fractional returns and exponentially weighted values using absolute tolerance 1e-15 and relative tolerance 1e-13. These comparisons reuse observations across overlapping windows. The 145 Java regressions, 16 isolated PostgreSQL tests and 84 Python regressions passed. All 44 historical payloads matched, and all 12 protected model registrations restored.

For the 50 newest cash quotes in the complete cut, source-to-durable-witness times ranged from 58.317 to 61.597 ms. The independent index observation took 20.190 ms. These are bounded, collocated stage observations. They do not establish representative analytical freshness, inference latency or forecast publication p99.

[Sanitized aggregate](evidence/price-history.json) ? [Checksums](evidence/SHA256SUMS)
