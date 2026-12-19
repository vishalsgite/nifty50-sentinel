# Matched performance and analytical freshness

## Matched acquisition and cohort controls

At ingress, the fixture independently matches receipt to the transport epoch and frame. It observes committed SQL and read-committed Kafka separately and uses the later observation for combined visibility. The matched capacity controls use the same 920 s synthetic event offset and fixed offered sequence. The coherent diagnostic cases below use a real synthetic decision boundary.

| Profile | Mode | Rate / seconds | Offered | Actual/sec | Accepted / duplicate | Rejected / missing | Combined p50 / p95 / p99 / max, ms |
| --- | --- | --- | ---: | ---: | --- | --- | --- |
| Reviewed baseline | Acquisition | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 74.36 / 108.03 / 138.55 / 280.89 |
| Reviewed baseline | Acquisition | 500 / 8 | 4,000 | 499.00 | 3,693 / 307 | 0 / 0 | 77.92 / 123.13 / 200.22 / 246.15 |
| Reviewed baseline | Full analytics + history | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 76.80 / 126.20 / 191.00 / 402.26 |
| Reviewed baseline | Full analytics + history | 500 / 8 | 4,000 | 500.00 | 3,693 / 307 | 0 / 0 | 102.85 / 198.63 / 328.67 / 389.84 |
| Sealed candidate | Acquisition | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 74.27 / 106.92 / 142.25 / 386.81 |
| Sealed candidate | Acquisition | 500 / 8 | 4,000 | 500.00 | 3,693 / 307 | 0 / 0 | 76.42 / 167.07 / 225.86 / 288.01 |
| Sealed candidate | Full extended | 250 / 150 | 37,500 | 250.00 | 34,616 / 2,884 | 0 / 0 | 79.84 / 164.76 / 278.13 / 684.95 |
| Sealed candidate | Full analytics + history | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 75.70 / 120.40 / 172.14 / 355.34 |
| Sealed candidate | Full analytics + history | 500 / 8 | 4,000 | 500.00 | 3,693 / 307 | 0 / 0 | 78.94 / 145.90 / 186.15 / 206.45 |
| Sealed candidate | Technical + financial | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 77.18 / 124.25 / 180.02 / 351.41 |
| Sealed candidate | Technical + financial | 500 / 8 | 4,000 | 500.00 | 3,693 / 307 | 0 / 0 | 79.39 / 149.66 / 193.07 / 224.16 |
| Sealed candidate | Technical | 250 / 95 | 23,750 | 250.00 | 21,924 / 1,826 | 0 / 0 | 75.55 / 118.30 / 191.99 / 429.45 |
| Sealed candidate | Technical | 500 / 8 | 4,000 | 500.00 | 3,693 / 307 | 0 / 0 | 78.06 / 125.86 / 205.40 / 237.12 |
| Source-aware repeat | Full extended | 250 / 150 | 37,500 | 250.00 | 34,616 / 2,884 | 0 / 0 | 79.41 / 129.98 / 184.54 / 294.24 |

All 186,000 scheduled offers across the candidate and source-aware repeat resolved to 171,700 accepted and 14,300 intended duplicates. Each accepted identity matched independently witnessed SQL and Kafka with zero rejection or unexplained missing observations. The 150-second full trials reached 278.13 ms and 184.54 ms p99. The gate remains unqualified because the first extended trial failed. The thresholds and sample counts remain attached to the aggregate stages. Compare profiles within the same rate and transport configuration. Combined visibility is the measured maximum per accepted identity, followed by the percentile calculation over those identities.

## Analytical obligation reconciliation

| Run | Source witnesses checked in LIVE / PRICE | Ready / leased / future / terminal at drain | Drain, ms |
| --- | --- | --- | ---: |
| Full analytics + history | 25,717 / 25,717 of 25,717 | 0 / 0 / 0 / 0 | 8,639 |
| Acquisition | 0 / 0 of 25,717 | 0 / 0 / 0 / 0 | 1 |
| Technical | 25,717 / 0 of 25,717 | 0 / 0 / 0 / 0 | 6,837 |
| Technical + financial | 25,717 / 25,717 of 25,717 | 0 / 0 / 0 / 0 | 7,852 |
| Full extended | 34,666 / 34,666 of 34,666 | 0 / 0 / 0 / 0 | 4,470 |
| Source-aware full extended | 34,666 / 34,666 of 34,666 | 0 / 0 / 0 / 0 | 4,983 |

A disabled lane has zero checks. The first full-analytics run checked all market sources and marked 52 of 52 filings and 82 of 83 completed historical results. The one unmarked historical result held two applicable unadjusted synthetic revisions. The first drain predicate counted ready and leased calculations, and missed that pending source. The source-aware harness accounts for unchecked market sources, eligible historical and financial intake, due historical windows, and persisted unpublished results. It requires two quiet samples 250 ms apart and retains the existing 12-second analytical drain bound. In the fresh repeat it drained in 4,983 ms, with 34,666 checked sources in each market lane, 50/50 completed history sources marked, 51/51 filings marked and zero unchecked sources, ready work, leased work, future work, terminals or unpublished results. SQL recorded 1,430 completed LIVE and 2,399 completed PRICE obligations, plus 37,018 LIVE and 11,232 PRICE superseded generations. The repeat used a separate fresh database. The first extended run ran after the four short profiles on the same fixture server, so the difference does not establish a durable performance margin.

## Current-boundary analytical diagnostics

| Independent diagnostic | Expected / witnessed listings | Numeric book / opening return / prior close return / opening gap | Coherent cut to last witness, ms | Maximum due-to-claim / freeze-to-result / result-to-witness, ms |
| --- | --- | --- | ---: | --- |
| Warm three-minute prior session | 50 / 50 | 50 / 50 / 50 / 50 | 3,091.26 | 3,049.20 / 29.80 / 8.21 |
| Current cut with opening prefix withheld | 50 / 50 | 50 / 0 / 0 / 0 | 3,397.83 | 3,365.26 / 59.94 / 8.71 |

C.1 measured two coherent cuts at 23,036 ms and 24,104 ms. Its 159.42681 s descriptive tail pooled five completed, lagged cohorts and omitted an independent denominator. The current controls are diagnostics with explicit expected listing identities and withheld counts. The cold sample withheld 50 opening returns with WARMUP. An independent SQL audit of the retained warmed sample additionally matched all 50 prior highs, lows and closes to their raw observations and verified 50 explicit exact-volume withholdings. The separate correction fixture witnessed all three linked timeframe successors in 544.32 ms, versus 16.065 s in C.1. It independently verified expectation withdrawal in 19.97 ms and returned HTTP 429 under explanation contention. The sealed hard-stop case resumed one logical obligation to one published result. The 150 ms market-cut-to-witness row is a lateness diagnostic. SNT-00 separately budgets 150 ms p99 from durable observations to incrementally materialized features and 150 ms p99 from full-cut launch to an immutable vector. The end-to-end consumer goal includes qualified downstream delivery and remains outside this fixture.

## Reproduction and resume

Build the sealed candidate with Java 21 and cached Maven dependencies. The candidate application source is `c3fed7b9d34c56c17ad7625e98d472092dd540bc`. The first matched capacity runs used the reviewed transport harness as compiled at that source. The source-aware and warmed package follow-up compiled tests at `8392416d4f0127ac8f899b125284a3c3941f1dc4` with byte-identical application code and JAR. Use the C.2 test sources for the exact coherent and source-aware follow-up. Keep the candidate and harness checkouts pinned when comparing artifact digests.

```powershell
mvn -B -ntp -o package
python scripts/snt05_oracle.py
powershell -File docs/snt-04r-05r-c.2/RUN_MATCHED_FIXTURE.ps1
powershell -File docs/snt-04r-05r-c.2/RUN_MATCHED_FIXTURE.ps1 -Profile full-extended -SkipPackaged
```

Use the developer Maven cache path explicitly if the shell has a different default. The script requires the pinned images already present locally. Containers are loopback-bound, labeled and unique to the trial. The script stops only its own containers. Keep their raw logs and credentials local under the ignored target directory. Preserve failed comparisons and identify the first unresolved boundary before a new configuration trial. The source-aware repeat and the packaged run are independent from the first matched schedule.

[Machine-readable measurements and SHA-256 inventory](evidence/results.json) ? [Prior C.1 cohort and failed matched evidence](../snt-04r-05r-c.1/OPERATIONAL_FRESHNESS.md) ? [Original SNT-00 timing budgets](../snt-00/PERFORMANCE_AND_CAPACITY_PLAN.md)
