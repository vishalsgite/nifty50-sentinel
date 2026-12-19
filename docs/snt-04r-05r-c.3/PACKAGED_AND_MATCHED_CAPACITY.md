# Packaged and matched capacity evidence

## Verified artifacts

The technical checkpoint is `b9d30eeb34fd7bf8ffe69466570758b1d709b426`. The financial and source-lifecycle checkpoint is `bdfd4d9677c24adafc2bfa95866d1182bde76b83`.
The final sealed runtime and harness use `5ddfcbd857cbd5fcd6489735977df67b0d799d69` with JAR SHA-256 `20ad4c8ee0236d66ff144b9ac2ddcf53e1e84567cf87da17966357f3e6483541`.

The final sealed qualification passed 121 default and 29 focused tests. The existing loopback history test during a separate clean replay returned a transient timeout while expecting a rate-limit response. No source or tolerance changed for its retry. The final default and selected tests included actual packaged acquisition, technical state, financial reuse, independent benchmark comparison, versioned market withdrawal, stale-grant replay, database transaction faults and process recovery. Raw broker-free fixture data remained local.

## Coherent all-50 diagnostic

- Technical checkpoint witnessed 50/50 with 300 exact SQL and 300 Kafka observations. All 50 qualified opening returns, prior-close returns and opening gaps. It counted 200 checkpoint hits, 200 suffix bars and 250 full replay bars. Last witness 2,688.28 ms from cut. Maximum ready wait 2,654.07 ms, freeze to persisted result 29.47 ms, and result to witness 8.52 ms.
- Final sealed artifact witnessed 50/50 with 300 exact SQL and 300 Kafka observations. All 50 qualified opening returns, prior-close returns and opening gaps. It counted 200 checkpoint hits, 200 suffix bars and 250 full replay bars. Last witness 4,217.42 ms from cut. Maximum ready wait 4,126.04 ms, freeze to persisted result 65.01 ms, and result to witness 18.34 ms.
- The final packaged PRICE scenario recorded 49 hits, 51 misses and 1 changed fact populations. It reconciled 152 exact SQL/Kafka observations.
- The separately observed synthetic index fixture produced one independently checked numerical relative return, rejected pre-receipt and post-withdrawal views, and retained the earlier authorized result.
- The observation correction produced 3 linked timeframe successors after 1,303.38 ms. Expectation withdrawal became visible after 24.20 ms, and a loaded explanation route returned HTTP 429.

C.2 reported warmed and cold diagnostic completions of 3.091 and 3.398 seconds. The C.3 samples use an explicitly declared expected population. The queue remains decisive in the final observation. A per-company freeze-to-persist maximum is distinct from the formal SNT-00 full immutable vector budget. These samples do not qualify either formal 150 ms p99 analytical stage or the complete decision-cut tail.

## Full analytics and history capacity

Across the matched and two extended trials, 102,750 scheduled offers resolved to 94,849 accepted identities and 7,901 intended duplicates. SQL and read-committed Kafka reconciled every accepted identity. The short 250/sec trial and both extended trials missed the 250 ms gate. The repeat still had eight ready jobs and one lease at the declared drain cutoff.

| Profile | Rate per second | Duration, s | Offered | Accepted / duplicate | Rejected / missing | Combined p50 / p95 / p99 / maximum, ms |
| --- | ---: | ---: | ---: | --- | --- | --- |
| technical-financial-history | 250 | 95 | 23,750 | 21,924 / 1,826 | 0 / 0 | 106.15 / 308.39 / 497.48 / 875.08 |
| technical-financial-history | 500 | 8 | 4,000 | 3,693 / 307 | 0 / 0 | 1,562.98 / 2,276.08 / 2,323.31 / 2,352.54 |
| full-extended | 250 | 150 | 37,500 | 34,616 / 2,884 | 0 / 0 | 123.91 / 445.50 / 869.10 / 1,346.04 |
| full-extended-repeat | 250 | 150 | 37,500 | 34,616 / 2,884 | 0 / 0 | 199.70 / 1,058.55 / 1,489.62 / 1,848.67 |

The independently observed boundary is the later of SQL and read-committed Kafka visibility for each accepted receipt. The harness retains the comparable 920-second synthetic event offset and measures visibility from observed ingress. Market-time freshness is measured separately in the coherent fixture. C.2 previously measured 172.14 ms in its short full trial and 278.13 and 184.54 ms in its extended trials.

### Source and state drain

- technical-financial-history drained for 12,127 ms. Ready 42, leased 1, future 0, terminal 0. Pending sources by lane {'unwitnessed': 0, 'live': 0, 'historyIntake': 15, 'financial': 0, 'history': 0, 'price': 0}. Technical checkpoint hits 76, suffix bars 76, full replay bars 930. Prepared financial hits 1,169, misses 50.
- full-extended drained for 11,505 ms. Ready 0, leased 0, future 0, terminal 0. Pending sources by lane {'financial': 0, 'historyIntake': 0, 'live': 0, 'unwitnessed': 0, 'price': 0, 'history': 0}. Technical checkpoint hits 51, suffix bars 51, full replay bars 1,489. Prepared financial hits 1,435, misses 50.
- full-extended-repeat drained for 12,153 ms. Ready 8, leased 1, future 0, terminal 0. Pending sources by lane {'price': 0, 'unwitnessed': 0, 'live': 0, 'historyIntake': 0, 'financial': 0, 'history': 0}. Technical checkpoint hits 55, suffix bars 55, full replay bars 1,060. Prepared financial hits 1,117, misses 50.

Docker exposed 12 logical processors and 8,162,918,400 bytes. Bounded runtime samples caught owner-row transaction lock waits and WAL sync waits. The tests retain per-stage latency, SQL aggregate timings, process CPU, heap, GC, WAL and observer measurements. The first extended snapshot accumulated 17.65 s of shared owner-row lock statements and 10.59 s of update owner-row lock statements. Its transaction p99 reached 306.29 ms and independent Kafka-observer p99 reached 796.68 ms. The original C.2 owner contention evidence remains relevant. These samples do not isolate pool wait or a single cause of the tail. The configured durability, scheduler layout and acceptance thresholds were retained.

## Reproduction

From the repository root with the pinned loopback images and cached Java 21 Maven dependencies, run:

```powershell
mvn -B -ntp -o package
python scripts/snt05_oracle.py
powershell -File docs/snt-04r-05r-c.3/RUN_BOUNDED_CAPACITY.ps1
```

For the focused repeat add `-ExtendedOnly`. The runner creates and stops distinct labeled loopback PostgreSQL and Kafka resources. The isolated lifecycle and package suite uses `mvn -B -ntp -o -Ppostgres-it "-Dtest=CalculationClosureIT,FinancialPostgresIT,TechnicalContractTest,PackagedAcquisitionITCase#measuresACurrentAllFiftyCutWithACompletePriorSyntheticSession+calculatesFromPackagedAcquisitionAndFinancialIntake+packagedWorkerRecoversACommittedResultAfterHardStopBeforeAcknowledgement" test` with the owned fixture environment in the C.2 reproduction recipe.

[Numeric result and obligation aggregates](evidence/results.json) · [SHA-256 inventory](evidence/SHA256SUMS) · [Current gate](CONSOLIDATED_ACCEPTANCE_MATRIX.md)
