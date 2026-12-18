# Broker-free qualification evidence

Executions were recorded on 18 December 2026 with Java 21.0.9, Maven 3.9.12, Docker Desktop, PostgreSQL 16.16 and Kafka broker 3.9.0/client 4.2.2. An independent compatibility run used PostgreSQL 16.15 with TimescaleDB 2.31.0. All cohorts, market fields, sessions and external authorization responses were fabricated fixtures. The original SNT-01 synthetic authority file remains unchanged. The SNT-02 fixture derives an exact 50-member edition with independently constructed numerical NSE-segment wire tokens. Observation output carries `SYNTHETIC` scope.

| Execution | Result |
| --- | --- |
| Clean Maven unit/contract verification | **68 passed**, including 25 acquisition cases and the 43 SNT-01 unit/configuration cases. Zero failures, errors or skips. |
| PostgreSQL and Kafka recovery run | **7 passed** on plain PostgreSQL and isolated Kafka. Covers same-second IDs, duplicate handling, exact cross-system sets, real SQL deadlock, injected SQL rollback, isolated Kafka outage, fenced replacement, candle revisions and the child hard stop. Zero failures, errors or skips. |
| Whole-gateway halt and fenced replacement | **1 passed** against PostgreSQL and Kafka. A second child started the complete gateway, subscribed to 50 synthetic keys, admitted one fixture observation, and halted at the SQL acknowledgement. The exact lease stayed reserved, the retired child was verified stopped, and a fenced replacement published the preserved observation ID. |
| TimescaleDB and dependent fault run | **20 passed**. Eight market SQL/Kafka cases including hypertable migration verification, one concurrent dependency pause test, nine gateway cases, one activation guard and one targeted SNT-01 migration/HTTP regression. Zero failures, errors or skips. |
| Healthy capacity profile | **1 passed**, five rate windows. 62,550 scheduled and delivered observations, 57,740 unique accepted observations, 4,810 intended adjacent duplicates, zero unexplained losses or rejections. SQL observation IDs and Kafka read-committed IDs matched exactly. |
| Packaged smoke | The non-root package ran as UID 10001 on a read-only filesystem and internal network with only PostgreSQL. V1–V4 applied. Unauthorized market status returned 401 and the authorized status was `DISABLED`. Database loss produced readiness 503 and liveness stayed 200. |

The recovery child exited with the expected hard-stop marker after Kafka committed and before the SQL acknowledgement. The SQL observation was already durable. One obligation remained pending and republishing created a physical Kafka duplicate with the same observation ID and one SQL row. The plain PostgreSQL run reproduced a real lock cycle with SQLSTATE `40P01` and verified exact replay. The compound test paused disposable Kafka and SQL containers together, saw two intake retry batches, restored PostgreSQL while Kafka was still unavailable, then restored publication and reconciled all ten IDs exactly. The fixture allocated a separate sentinel claim alongside an S1-equivalent consumer. No actual S1 or S2 application ran in the fixture.

The ring admits bounded frames and one bounded writer batch. The controlled cold-start sample and a failed first attempt at the load harness were kept in the execution evidence. That attempt hit an inconsistent Kafka Admin reporting timeout while collecting log sizes. The measured repeat used corrected Admin inspection settings and the same application durability configuration. Capacity measurements preceded the final source-grant guard test and calendar artifact validation additions. These do not change admission or outbox operation for the measured fixture scope.

## Capacity

Each rate used the same normalized and durable path, with warmup of 50 labeled observations reported outside the measurement windows. The generator varied frame sizes, token activity, quantities, late source seconds, depth and adjacent identical observations. An intended input slot was timed from its schedule and still counted when batching delayed the callback. The SQL target starts at completion of the binary message at the application callback, and ends when the transaction returns its commit acknowledgement. Combined visibility is the later of Sentinel's persisted Kafka acknowledgement and the independent read-committed consumer's receipt. The machine-readable record includes sample counts and p50, p95, p99 and max for each stage, gaps or missing samples, source scheduling, queue and resources. [Full synthetic measurements](evidence/capacity-20261218.json).

| Offered rate | Duration | Offered / accepted / duplicates | SQL p99 | Combined p99 | Peak durable publication backlog / drain |
| --- | --- | --- | --- | --- | --- |
| 50/sec | 12 s | 600 / 554 / 46 | 65.9 ms | 136.8 ms | 50 / 94 ms |
| 100/sec | 12 s | 1,200 / 1,108 / 92 | 69.0 ms | 130.6 ms | 50 / 46 ms |
| 250/sec | 75 s | 18,750 / 17,308 / 1,442 | **78.2 ms** | **136.1 ms** | 50 / 98 ms |
| 500/sec | 60 s | 30,000 / 27,693 / 2,307 | 94.0 ms | 155.3 ms | 84 / 94 ms |
| 1,000/sec | 12 s | 12,000 / 11,077 / 923 | 141.1 ms | 295.7 ms | 256 / 94 ms |

The 250/sec trial meets the preliminary ≤250 ms p99 SQL durability objective for this 75-second fixture. Its combined p99 also met 250 ms. The 1,000/sec burst exceeded 250 ms on the combined boundary while draining with no loss. Peaks include the 50-row warmup and per-run drain is from the end of the measured source to exact queue/Kafka reconciliation. The only Kafka replica in this test has RF=1. The SNT-00 full-session repeats, replicated failure domain and live freshness claims remain open. No market or predictive qualification follows from these synthetic windows.

The PowerShell harness is syntax-checked. The machine evidence used equivalent native Docker and Maven commands in the approved terminal because standalone script execution was restricted on the verification host. [Installer configuration and reproduction](OPERATIONS.md) [Requirement matrix](ACCEPTANCE_MATRIX.md).
