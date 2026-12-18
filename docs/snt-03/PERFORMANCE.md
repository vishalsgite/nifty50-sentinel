# Measured fixture performance

PostgreSQL 16.15 with TimescaleDB 2.31.0 on local Docker Desktop and Java 21. Each sample used independent all-50 synthetic membership and generated complete candles. To exercise the storage envelope, the corpus producer supplies bounded responses directly to the normal assessment, checkpoint and SQL writer. These rates measure local ingestion and indexing. The separate HTTP fixture checks enforce the configured REST limits.

| Actual observation | Month shape | Year shape |
| --- | ---: | ---: |
| Dated range / daily sessions | 32 calendar days / 22 sessions | 365 calendar days / 260 sessions |
| Additional intraday sample | One full 375-minute session for all 50 | One full 375-minute session for all 50 |
| Data rows / exact committed identities | 19,850 / 19,850 | 31,750 / 31,750 |
| Initial open checkpoint backlog / completed | 1,150 / 1,150 | 13,050 / 13,050 |
| Submission planning and enqueue | 633.3 ms | 3,783.0 ms |
| Corpus execution | 15.96 s | 155.31 s |
| SQL finish stage | 2,145 rows/s | 364 rows/s |
| Corpus stage including lease, reconcile and witness | 1,244 rows/s | 204 rows/s |
| Read 375 minute rows for one listing p95 | 21.19 ms | 21.79 ms |
| Read daily range for one listing p95 | 11.89 ms | 18.67 ms |
| Split-basis projection of 375 rows p95 | 7.11 ms | 5.11 ms |
| JVM CPU consumed during corpus stage | 7.78 s | 24.39 s |
| Sampled JVM heap high-water | 108.6 MiB | 144.0 MiB |
| Historical tables and index growth during execution | 14.88 MiB | 30.63 MiB |

The month run wrote 150 existing live SQL journal admissions in a baseline trial and 150 under history load. Live journal commit p95 was 16.07 ms baseline and 14.68 ms during overlap. The existing Kafka outbox acknowledged all 150 overlap identities during corpus execution. An independent read-committed consumer matched all 300 baseline-plus-overlap IDs to the SQL acknowledgements. There were no extra physical observation records and the live outbox drained. The year run measured the live SQL slice without Kafka. Small-sample variance, rate and host conditions restrict comparisons. The SNT-02R combined SQL and independent Kafka visibility gate at 250/s remains open.

One tested provider correction kept the two original IDs, created one successor revision and took 12.634 ms from acquisition timestamp to committed visibility witness. In the highly bounded fault test, a retry of the retained fenced SQL payload after deadlock and connection termination committed and became witnessed in 13.79 ms. The preceding outage, lease expiry and provider refill are separate recovery intervals.

A three-year daily shape at 260 sessions/year and 50 listings is a **39,000-row projection** before corrections, gaps and new listings. No longer workload or production fault domain was qualified. The mixed fixture storage growth excludes initial queue tables before processing, WAL, backups and independent storage replication. Broker latency, TLS/outage co-tenancy and physical backup/disposal behavior need their own approved executions.

[Month machine evidence](evidence/month.json) · [Year machine evidence](evidence/year.json) · [Recovery evidence](evidence/fault-recovery.json) · [Artifact and test verification](VERIFICATION.md)
