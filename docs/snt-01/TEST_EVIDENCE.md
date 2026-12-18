# SNT-01 qualification evidence

Executed on 18 December 2026 using Java 21.0.9, Maven 3.9.12 and Docker Engine 29.9.3. Every database run used a disposable Sentinel-only PostgreSQL instance and the supplied synthetic fixture or an intentionally altered copy. Spring Boot is 4.1.3. Test and package runs used the pinned images, with the Maven dependencies available in the local cache.

| Execution | Actual result |
| --- | --- |
| PostgreSQL 16.16, `mvn -B -ntp -o -Ppostgres-it verify` | 57 passed, 0 failed, 0 errors, 0 skipped. 14 configuration cases, 29 reference/numerical cases and 14 PostgreSQL/persistence/HTTP cases. |
| PostgreSQL 16.15 with TimescaleDB 2.31.0, `mvn -B -ntp -o -Ppostgres-it -Dtest=ReferencePostgresIT clean verify` | Clean compilation and packaging. All 14 PostgreSQL cases passed, 0 failed, 0 errors, 0 skipped. This qualifies compatible ordinary reference tables with the extension installed. |
| Digest-pinned Docker package | Image built and started with Java 21.0.13.1, UID 10001, a read-only filesystem and an internal network. Liveness/readiness were 200, an unauthenticated read was 401, and the authorized HTTP view returned exactly 50 fixture members and 1.00 reported weight. CLI returned `ACCEPTED` with 51 submitted and 0 rejected, then `ALREADY_ACCEPTED` with the same edition. On stopping the isolated database, readiness was 503 and liveness remained 200. |
| Repository verification | All twelve files under `docs/snt-00` matched their original SNT-00 tree at `30e20c810535269c97e02b9219fb753c8e830724`. See the [phase tracker](../project/PHASE_EXECUTION_TRACKER.md) and the [acceptance matrix](ACCEPTANCE_MATRIX.md). |

## Verification details

- The original fixture SHA-256 was `26f0bd0c9ddd9d6f00ae0f0c0eb9ab24133f51ae2220bb47260138963c8866cf`. It admitted 50 unique synthetic member slots, 50 primary Kite token mappings, one alternate listing sharing its member's ISIN, three sectors and one action revision. The initial import submitted 51 records and rejected zero. Decimals reconciled to 1.00 total reported weight, 50 reported and zero missing. A byte-for-byte replay retained the edition UUID and its original knowledge boundary.
- The expected weights came from a fixed independent two-tier calculation. Tests proved invalid bounds and precision are rejected and that a 49-row rounded observation remains `0.99` with an uncovered range of `0.00755` to `0.01245`. Fixture and unavailable facts remain explicitly scoped. The API requires a bearer and an explicit synthetic scope to read a synthetic view.
- At exact publication witness equality and one microsecond before an effective rebalance, the earlier eligible state remained visible. At the first effective instant and strictly after the known cutoff, the new state was selected. Tests compared an explicit IST offset with the UTC equivalent. Cases included separate old/new token, symbol rename/alias, token reuse after replacement, temporary suspension, same-issuer ISIN succession, and a late action withdrawal. An expired source withheld earlier data at the current authorization check.
- A wrong database name was rejected before creating any Sentinel schema in that database. Both migrations applied to an empty schema and repeated startup preserved schema history and reference state. An induced late SQL error rolled back the entire candidate edition and its projections. A process restart between the data commit and visibility witness was recovered using identical bytes, while an expired unwitnessed candidate could be superseded without binding unrelated identities. Concurrent competing transactions produced one accepted successor and one rejected candidate. A pinned concurrent reader observed 25 complete views of the original edition.
- Tests and package checks used only generated test credentials and invented reference artifacts. Application runtime dependencies and checked routes contain no broker authentication client or order endpoint. BSS, S1, S2 and GMIE were not deployed or changed in this run. No market-data provider call, credential exchange, licensed data retention, real or test trade, order or predictive model was exercised.

## Observations

Paired latency measures one in-process current-knowledge token lookup through the effective slice and one 50-member weight query, including JDBC, validation and decoding. The probe sampled 120 pairs with one already admitted edition after application startup. It recorded one existing-run full fixture import transaction including parse, audit, admission and post-commit witness. `EXPLAIN` used `reference_token_pkey`. PostgreSQL also had the as-of, ordered slice and sector indexes used by historical correctness and cohort queries. Reader tests held a historical cut during a concurrent update.

| Isolated runtime | Initial import elapsed | Paired query p50 / p95 | Table/index footprint |
| --- | --- | --- | --- |
| PostgreSQL 16.16 | 303 ms | 18.837 / 37.723 ms | 737,280 bytes |
| PostgreSQL 16.15 with TimescaleDB 2.31.0 | 131 ms | 19.851 / 27.288 ms | 737,280 bytes |

These are local Docker Desktop samples with one reference edition, fixture JSON and loopback database networking. They provide no long-history throughput, acquisition-rate, operational durability or forecast-skill inference. The running package sampled 192 MiB of memory out of its 512 MiB limit and 0.35% CPU at a single idle observation. The SNT-02 planned 250 observations/sec and 250 ms durable visibility experiments remain open. Java/CLI health qualification and all-50 reference reconciliation do not establish predictive performance.

## Reproduce

Use the [verification harness](../../scripts/verify-snt-01.ps1) under your approved PowerShell execution policy. The harness parses on Windows PowerShell. The qualification above used native Maven/Docker commands because the host policy blocks unsigned script execution. The host's policy was preserved.

```powershell
mvn -B -ntp clean verify
.\scripts\verify-snt-01.ps1 -Container
.\scripts\verify-snt-01.ps1 -Timescale
```

Equivalent steps are to start a fresh pinned database with a random `sentinel_it_<12 lowercase hex digits>` name, a generated password and a random loopback port. Confirm readiness using `pg_isready`. Export `SENTINEL_IT_DB_URL=jdbc:postgresql://127.0.0.1:<port>/<database>`, `SENTINEL_IT_DB_USER` and `SENTINEL_IT_DB_PASSWORD` for that database, then run the `postgres-it` Maven profile. For TimescaleDB, use the separately pinned test image from the harness, verify the extension in this disposable database and run the targeted integration class with that profile. Unit and integration reports are under `target/surefire-reports` on each run.

Build the packaged jar with `mvn -B -ntp package` and the image with `docker build --network none -t nifty50-sentinel:snt01 .`. For an isolated smoke check, attach the package, fixture CLI and newly provisioned database to a private internal Docker network, inject independent environment credentials and mount the fixture read-only. Exercise `/actuator/health/liveness`, `/actuator/health/readiness`, the bearer-protected reference GET and the two import dispositions. Stop the isolated test DB and verify readiness goes to 503 while liveness stays 200. Remove the resources from your own test session after the check. [Configuration](CONFIGURATION.md) [Import contract](REFERENCE_IMPORT.md) [Acceptance matrix](ACCEPTANCE_MATRIX.md).
