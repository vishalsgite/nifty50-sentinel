# Performance root cause and remediation

The first current matched run used a sealed V9 artifact, fresh loopback TimescaleDB/PostgreSQL and read-committed Kafka, and synthetic packets with the previously used 920-second event lag. The 50/100/500/1,000 tiers ran for eight seconds and the 250 tier ran for 95 seconds. Each rate measured source scheduling, source delivery, SQL durability, Kafka acknowledgement, independent visibility and drain. The synthetic event lag is excluded from receipt-to-visibility latency.

| Mode | Scheduled | Accepted | Planned duplicates | Rejected / missing | SQL p99, ms | Combined p99, ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Acquisition | 23,750 | 21,924 | 1,826 | 0 / 0 | 97.96 | 183.01 |
| Technical | 23,750 | 21,924 | 1,826 | 0 / 0 | 135.15 | 256.10 |
| Technical and financial | 23,750 | 21,924 | 1,826 | 0 / 0 | 186.94 | 386.18 |
| Technical, financial and historical import | 23,750 | 21,924 | 1,826 | 0 / 0 | See machine evidence | 347.62 |

All 20 rate-mode combinations in this instrumented run reconciled accepted SQL identity sets and independent Kafka identity sets. The previous 905 rejected plus 183 missing observations at 250/sec did not reproduce. This first run still missed the required p99 in all three analytics modes. Its history import ran concurrently. The later synthetic-eligibility fix also restores technical history catch-up for reference editions governed by the fixture grant without a separate approval-expiry timestamp, which changes the amount of downstream history work between these runs.

The acquisition and technical 250/sec offered-to-receive p99 were 35.37 and 35.43 ms. Normalization p99 was 0.2573 and 0.2718 ms. The technical run's receipt-to-SQL p99 increased from 97.96 to 135.15 ms and SQL-to-Kafka acknowledgement p99 from 74.11 to 104.41 ms. Profiling the complete technical mode found **74,926** calls to the nested calculation-work upsert, accounting for **4,102.71 ms** of PostgreSQL statement execution. One outbox statement group accounted for 19.37 seconds over 3,270 calls. Those observations support reducing queue write round trips inside the synchronous witness. They do not establish the cause of every latency tail or of the older FENCED and NOT_DISPATCHED bursts.

V10 replaces per-key V8 trigger calls with a set-based write over the same newly witnessed transition rows. It keeps authorized scope and session bounds, coalesces by logical bucket, orders the upserts, preserves the newest eligible source and increments the ownership generation on changes. No freshness window, lease or durability boundary was relaxed. V11 corrects synthetic history eligibility and allows both host and database clocks to mature operational cutoffs. The sealed fixture retry also models independent synthetic heartbeats, so quiet assertion time does not masquerade as a gateway or calculation failure.

PostgreSQL profile figures cover all tiers and nested SQL. They cannot be added to component p99 measurements. Independent SQL/Kafka p99 is computed from the actual per-observation maximum of independently witnessed availability times. The V11 harness also separates ready, leased, future and terminal work and records attempted intake, decoder and terminal populations separately. SQL profile categories are retained without statement literals.

[Instrumented V9 run and workload profiles](evidence/matched-capacity-v9.json) · [Closure matrix](CONSOLIDATED_ACCEPTANCE_MATRIX.md)



## Final sealed V11 matched run

| Mode | p50, ms | p95, ms | p99, ms | Max, ms | V9 p99, ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Acquisition | 85.50 | 132.40 | 186.98 | 280.57 | 183.01 |
| Technical | 87.94 | 168.06 | 268.36 | 463.07 | 256.10 |
| Technical and financial | 90.19 | 169.91 | 255.82 | 434.94 | 386.18 |
| Technical, financial and history | 93.93 | 192.48 | 299.35 | 468.55 | 347.62 |

The 95-second trials each delivered 23,750 scheduled observations at 250/sec. Each reconciled 21,924 accepted identities and 1,826 planned duplicates.

- Acquisition passed the 250 ms p99 measurement with 21,924 independently timed accepted observations.
- Technical missed the 250 ms p99 measurement with 21,924 independently timed accepted observations.
- Technical and financial missed the 250 ms p99 measurement with 21,924 independently timed accepted observations.
- Technical, financial and history missed the 250 ms p99 measurement with 21,924 independently timed accepted observations.

Across the 20 mode/rate trials, the harness offered 147,800, accepted 136,444 and classified 11,356 intended duplicates. There were 0 rejected, 0 missing and 0 accepted IDs missing at the Kafka observer. The per-rate results retain actual delivered rates, detailed rejection and scheduling counters, latency distributions and the resource samples.

At 500/sec the eight-second trials recorded combined p99 values of 191.90, 405.87, 311.49, 1510.13 ms in the same mode order.

At 1,000/sec the eight-second trials recorded combined p99 values of 296.05, 1202.07, 1327.55, 770.85 ms in the same mode order.

| Mode | End of 250/sec ready / leased / future / terminal | End of bounded drain ready / leased / future / terminal | Drain, ms |
| --- | --- | --- | ---: |
| Acquisition | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 | 2 |
| Technical | 69 / 1 / 0 / 0 | 0 / 1 / 0 / 0 | 12,113 |
| Technical and financial | 91 / 1 / 0 / 0 | 0 / 0 / 0 / 0 | 11,277 |
| Technical, financial and history | 91 / 0 / 0 / 0 | 24 / 1 / 0 / 0 | 12,060 |

The end-of-mode drain applies after the final burst. It does not set the individual sustained trial deadlines or establish freshness under market conditions. Persistent ready or leased work at the drain bound remains incomplete.

For the technical mode, the top work-write group changed from 74,926 nested calls and 4,102.71 ms in V9 to 37,605 calls and 3,269.93 ms in V11. The measured outbox group that processed 34,361 rows fell from 19,370.93 ms to 4,837.77 ms. These are actual grouped statement metrics. Concurrent activity, resource distribution and source eligibility differ between runs, so the measurements do not isolate a causal contribution to the total p99 by subtraction.

[Final V11 machine evidence](evidence/matched-capacity.json)

## Extended full-analytics repeat

The extended 150-second full-analytics repetition offered 37,500 observations at 250/sec. It reconciled 34,616 accepted identities, 2,884 intended duplicates, 0 rejected and 0 missing. The 34,616 paired timings gave p50 94.44 ms, p95 208.07 ms, p99 312.40 ms and maximum 493.02 ms. After 8,911 ms of analytical drain, work had 0 ready, 0 leased, 0 future and 0 terminal rows. [Extended machine evidence](evidence/extended-concurrent-capacity.json)

## Calculation visibility from durable witnesses

| Endpoints | Matched full mode n | p50 / p95 / p99 / max, ms | Extended n | p50 / p95 / p99 / max, ms |
| --- | ---: | --- | ---: | --- |
| Latest source witness to candle persistence | 1,377 | 401.36 / 7,333.58 / 9,852.18 / 12,571.16 | 1,618 | 348.23 / 5,594.38 / 9,956.68 / 13,732.14 |
| Frozen input cut to technical witness | 1,231 | 37.29 / 91.45 / 147.89 / 225.65 | 1,056 | 38.58 / 88.71 / 136.32 / 209.69 |
| Observation witness to book witness | 101 | 1,336.80 / 3,737.94 / 4,436.52 / 4,487.69 | 96 | 784.71 / 3,779.15 / 4,858.26 / 4,892.68 |
| Filing receipt to filing witness | 55 | 409.11 / 876.46 / 1,602.07 / 2,371.60 | 51 | 298.36 / 821.00 / 1,044.88 / 1,211.60 |
| Linked price witness to numeric valuation witness | 1,488 | 497.86 / 5,841.07 / 11,090.95 / 11,944.24 | 1,712 | 398.44 / 5,867.92 / 13,180.17 / 14,758.78 |
| First frozen cut to complete 50-subject technical cohort | 5 | 31,321.19 / 124,071.65 / 138,285.86 / 141,839.41 | 5 | 41,119.62 / 159,278.85 / 159,426.81 / 159,463.80 |
| Frozen correction cut to linked successor witness | 1,667 | 36.55 / 87.55 / 2,425.93 / 3,261.28 | 1,700 | 37.03 / 70.95 / 105.74 / 210.09 |

The matched column aggregates persisted results across all five full-analytics rates. The extended column uses the single 150-second trial. The query measures distinct database witness clocks and includes only results with a recorded endpoint. The five complete cohort samples per run are descriptive. Invalidation propagation and authenticated explanation latency remain unmeasured. [Aggregate stage evidence](evidence/stage-latency.json) ? [Read-only aggregation](evidence/stage-latency.sql)

## Reproduction

Use a disposable, loopback-only fixture namespace with TimescaleDB/PostgreSQL 16 and transactional Kafka. PostgreSQL starts with `shared_preload_libraries=timescaledb,pg_stat_statements` and `pg_stat_statements.track=all`. Create the profile extension in the fixture database, and reset its counters between modes. The profile data identifies statement categories and includes nested calls. Run the package integration tests separately so their source traffic and assertions do not perturb the capacity measurement.

```powershell
mvn -B -ntp -o "-Dmaven.repo.local=$env:USERPROFILE/.m2/repository" clean verify
& "$env:JAVA_HOME/bin/java.exe" "-Duser.timezone=UTC" "-Dloader.path=$classes,$assertJ" `
  "-Dloader.main=com.zerored.sentinel.market.store.MarketCapacityIT" `
  "-Dsentinel.fixture.analytics=$mode" "-Dsentinel.fixture.rates=50,100,250,500,1000" `
  "-Dsentinel.fixture.maximum-seconds=8" "-Dsentinel.fixture.sustain-250=true" `
  "-Dsentinel.fixture.sustained-seconds=95" "-Dsentinel.fixture.continue-rates=true" `
  "-Dsentinel.fixture.market-lag-seconds=920" -cp $seal `
  org.springframework.boot.loader.launch.PropertiesLauncher $artifacts
```

Set `$classes` to the fixture test classes, `$assertJ` to the locally resolved AssertJ JAR, and `$seal` to the hashed application JAR. Use a separate `$artifacts` folder per mode. For the longer repetition, use the full-analytics mode, rates 250 and a sustained duration of 150 seconds. The same sealed artifact and a fresh fixture database were used. The fixture supplies `SENTINEL_IT_DB_URL`, `SENTINEL_IT_DB_USER`, `SENTINEL_IT_DB_PASSWORD` and `SENTINEL_SNT02_KAFKA` through process environment variables. Analytics modes start the application context from the sealed JAR under the workload driver. Acquisition uses the same packaged gateway, normalizer, journal and outbox from the driver process through a synthetic transport. The independent sealed acquisition-process and TCP fixture checks are reported separately. [Packaged end-to-end evidence](PACKAGED_ALL_50_QUALIFICATION.md)
