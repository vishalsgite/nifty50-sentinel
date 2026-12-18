# Historical architecture and storage

A versioned Sentinel job compiles the historic universe into bounded listing, source, interval and session-date requests. The reference engine supplies effective identity as known at the explicit reference cut. The existing hash-checked calendar edition supplies session segments. Local exclusions are checkpointed. Independent workers claim due requests, enforce a durable source budget, validate the provider reply and persist dispositions and exact changed row identities. A later transaction publishes a knowledge witness. Read-only queries select visible revisions and project supported actions using the requested cut.

Sentinel owns these application records and decisions. S1 and S2 are engineering references. S1's bounded backfill and coverage ledger informed the separate expected and observed accounting. S1's PostgreSQL outbox claim and recovery patterns informed fencing and committed obligations. Its Kafka power-loss and SQL deadlock findings motivated independent exact-set comparisons and fault injection. S2's Decimal oracles and explicit observation and availability cuts informed separate numerical and temporal tests. [Sentinel source pins](../project/UPSTREAM_REVISIONS.md) · [S1 backfill](https://github.com/vishal-gite/market-data-service/tree/c8bdbbdc230139776f937e9f690af272dd237f43/src/main/java/com/marketdata/historical) · [S2 qualification methods](https://github.com/vishal-gite/market-analytics-service/blob/35d097dd9b412c791f2fcdb88acaa2399008f316/docs/11-roadmap/NIFTY_F4_F4R_QUALIFICATION.md)

## Physical model

| V5 relation | Purpose |
| --- | --- |
| `history_job`, `history_job_window` | Immutable request intent, due time, cancellation and shared checkpoint membership. |
| `history_window` | Dated manifest, deterministic identity, serial source window key, priority, retry deadline, attempt count and fenced lease. |
| `history_result` | One terminal outcome per window, source receipt and digest, response errors, expected/missing/conflicting counts and masks, publication and acquisition clocks, retention deadline and later durable knowledge witness. |
| `history_revision` | Separate provider, listing, basis, interval and bucket history. Links predecessor identity and the result, stores exact typed JSON OHLCV and timestamp spelling, and pins reference edition and calendar digest. Covered rows use a bounded indexed lookup on canonical listing, basis, interval, date and bucket. |
| `history_request_budget` | One database-visible rate and cool-down row per provider profile shared by processes in the installation schema. |

The historical revision tables are ordinary PostgreSQL relations on the Sentinel PostgreSQL/TimescaleDB platform. Version-chain and identity constraints are available with this layout, and the existing live observation hypertable remains independent. Hashes and predecessor IDs support reconciliation after expiry without retaining price values indefinitely. PostgreSQL durability is the acceptance boundary. Known commit ambiguity is resolved by reading the checkpoint and its witness. Schema changes are additive, with the existing V1–V4 migration bytes preserved.

Historical bounded queries and revision IDs are the integration surface. A per-candle Kafka outbox would duplicate historical delivery obligations and introduce backlog on the live market topic. A future explicitly authorized batch publication would require its own contract, idempotency and committed outbox. Parquet/Iceberg/Garage adds a second knowledge/view and purge boundary. The measured synthetic corpus fits SQL, so columnar archival is deferred until an entitled read/write workload and retention cost justify it.
