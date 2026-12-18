# Historical installation, scheduling and recovery

Use the Sentinel installer inputs for an owned PostgreSQL database and validated schema. The migration owner applies V1–V5. The fixture runtime role needs SELECT/UPDATE/INSERT on historical tables and identity-sequence rights, existing reference SELECT and live candle revision SELECT for comparison. The retention activity needs UPDATE for candle payloads. Keep migration DDL and reference import privileges separate. Use durable SQL data/WAL mounts, synchronous commit, fsync, workload-specific backup and validated physical disposal. History needs no Kafka topic, object-storage mount or live provider flags. The same app can run solely with Sentinel SQL and the local fixture.

| Configuration under `sentinel.history` | Purpose |
| --- | --- |
| enabled | Default false via `SENTINEL_HISTORY_FIXTURE_ENABLED`. Remains false on actual deployments. |
| fixture-endpoint | Fixed literal IPv4 loopback HTTP origin with explicit port. No DNS, external URI, redirect or proxy. The profile uses synthetic credentials only. |
| read-bearer, operator-bearer | Separate protected secrets for bounded reads and job operation. |
| calendar-file, calendar-sha256 | Approved fixture edition, authority metadata and digest. |
| fixture-expires-at, retention | Source access deadline and bounded retained lifetime. Query visibility ends at the earlier limit and a bounded job scrubs expired values. Real purge including backups remains an external gate. |
| reference-provider, fixture-basis, intervals | Kite cash mapping and the declared fixture price basis. Default UNKNOWN. Enabled interval subset drawn from MINUTE, FIVE_MINUTES, FIFTEEN_MINUTES and DAILY. |
| maximum-days, candles-per-request, maximum-windows, maximum-planned-candles | Bounds on date range, query splitting, queue and request expansion. |
| workers, requests-per-second, attempts, timeout, lease, poll-delay | Bounded worker pool, shared rate within the installation, retries and separate HTTP timeout and database claim lifetime. Job input supplies due time, date scope, instruments, intervals and priority. |

Submit the exact intended request with a durable job UUID. Observe job status and as-of coverage. Plan exclusions such as holiday, closed session, unknown membership, suspension and unmapped listing are recorded without consuming the REST budget. Equal canonical windows share checkpoints. Unfinished claims expire and must be reacquired before completion. The writer checks claim fence, active owners and scope in the completion transaction. Concurrent ownership and cancel-before-next-request safeguards prevent stale acceptance. A stopped process can leave an HTTP request's outcome uncertain. A later bounded retry can repeat the network read, while persisted identities remain idempotent. Rate limits and jitter apply to every repeat. A durable successful result only needs its knowledge witness after restart. If a PostgreSQL deadlock/serialization rollback is recognized, retry the fenced result commit with its retained in-process payload. A lost process or broken transaction falls back to the persisted lease.

The public-facing cutoff uses the authoritative knowledge clock and must be revalidated after restart, with synchronized clocks for actual acquisition. Broker-free qualification uses loopback only. A named disposable database can be stopped without touching upstream services. [BSS and rights prerequisites](PROVIDER_CAPABILITIES.md)
