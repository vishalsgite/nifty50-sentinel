# Installer configuration contract

| Setting | Default | Bounds and purpose |
| --- | ---: | --- |
| `sentinel.calculations.workers` | 2 | 2–4 fresh workers. PRICE uses one and LIVE uses the rest. Values of 1 in older configuration must be updated before restart. |
| `sentinel.calculations.background-workers` | 2 | 1–4 workers for HISTORY, FINANCIAL and deferred LIVE repair. Each scheduled turn claims at most one work item. |
| `sentinel.calculations.coordination-concurrency` | 2 | 1–4 concurrent source-discovery, witness and retirement operations. |
| `sentinel.calculations.reconciliation-poll` | 250 ms | 50 ms–10 s wait after each source or maintenance poll. |
| `sentinel.calculations.poll` | 250 ms | 50 ms–10 s wait after each calculation poll. |
| `sentinel.calculations.batch` | 16 | 1–100 per fresh-worker turn. Historical and financial repair page sizes retain their separately configured bound. |
| `sentinel.calculations.market-reconcile-page` | 256 | 1–1,024 source witnesses per market lane and transaction. |

Changing these settings requires a controlled restart. If automatic calculation is enabled, the configured `spring.datasource.hikari.maximum-pool-size` must be at least fresh workers plus background workers plus coordination concurrency plus two. This constrains configured concurrency. Verify actual pool wait under the intended profile. Keep both automatic calculation flags disabled by default and continue applying the fixture grant and source rights before enabling either.

V14 is additive to the Flyway history. It changes the predecessor index to enforce a unique non-abandoned successor, and adds lineage and source checkpoints. Schedule the migration with writers stopped on the owned schema. Verify V1–V13 checksums, migration history and the count of existing unwitnessed rows before resuming. Legacy witnessed rows preserve their knowledge time. An earlier unwitnessed operational row lacking grant-instance proof requires a fresh qualified calculation before it can be superseded. An in-flight V13 repair with no recorded grant binding may restart from a new qualified freeze and rely on idempotent revision persistence. Raw PostgreSQL and Kafka configuration and ACLs retain their existing ownership.

Operational signals include `sentinel.calculation.source.checked`, `sentinel.calculation.coordination.delayed`, `sentinel.calculation.coordination`, `sentinel.calculation.handler` and `sentinel.calculation.due.to.claim`. Combine them with unchecked market source counts, ready work age, pending unobserved revisions, outcome counts and the independent SQL/Kafka gate. Alert thresholds should come from the approved workload and freshness profile.

[Machine-readable settings](installer.json) · [Upgrade and work accounting](SOURCE_OBLIGATION_AND_INVALIDATION_ACCOUNTING.md)
