# Packaged qualification and timing

Java 21 Spring Boot, the frozen CPython 3.12.10 and NumPy 2.2.6 worker, PostgreSQL 16, and Kafka 3.9 ran on isolated loopback fixture resources. PostgreSQL applied all 25 migrations. A separate Java read-committed consumer used its own database. The 141 Java and 84 Python regressions passed. All 43 historical evidence payloads matched and 12 historical registrations restored.

The fresh complete cut issued all 450 company and nine index forecasts. Every delivered forecast on that cut matched the exact corrected worker response and immutable JDBC result. Across 13 logical jobs, 648 company and 11 index forecasts issued locally, with two company and two index forecasts withheld. The independent consumer reconciled 12 initial forecast events carrying 612 dispositions, with a 51-obligation replay batch suppressed before delivery after source revocation. It observed 13 invalidations and two outcome revisions. Two redeliveries preserved original event IDs. A consumer without the recipient key recorded 28 rejections and zero forecast receipts. No logical obligation remained unexplained.

The full test induced Kafka interruption, PostgreSQL restart, broker commit before SQL acknowledgement, publisher process stop, consumer process crash before offset acknowledgement, a fenced lease retry, and revocation before and after observed delivery. The reference probe replayed observed lifecycle records in reverse into a separate journal and checked expiry, scope, strict knowledge, independent A+B+C joins, shared lineage, outcome correction and schema refusal. A second packaged run expired a grant in the outbox backlog and observed only its invalidation. It then replaced a model under a new artifact identity while preserving the old numerical result digest and linking the successor forecast.

The nine complete-cut submissions were fresh and occurred before fault injection. The table uses SQL and independent consumer clocks, with no previously issued job included in the fresh sample. SQL write timestamps mark the persistence transaction, and the later visibility witness establishes its prior commit. Forecast visibility and outbox insertion share the same commitment. The recorded broker timestamp marks its subsequent acknowledgement in SQL.

| Stage | Median | Maximum |
| --- | ---: | ---: |
| Schedule to claim, including queue wait | 970 ms | 1,876 ms |
| Python inference | 33.4 ms | 74.4 ms |
| Java validation | 2.24 ms | 12.12 ms |
| Claim to result write | 66.2 ms | 144.9 ms |
| Result write to post-commit visibility witness | 76.3 ms | 89.6 ms |
| Visibility to outbox write within the same transaction | 15.7 ms | 32.0 ms |
| Outbox write to publisher claim | 1,291 ms | 1,663 ms |
| Publisher claim to recorded broker acknowledgement | 58.7 ms | 1,760 ms |
| Recorded broker acknowledgement to independent knowledge witness | 65.6 ms | 295.5 ms |
| Schedule to independent knowledge witness | 2,670 ms | 3,173 ms |

The whole fresh cut was independently visible after **3,297 ms**. Across 13 invalidations, revocation to outbox creation took 60.8 ms median and 207.2 ms maximum. Revocation to independent knowledge took 734.8 ms median and 20.12 s maximum, including a deliberately delayed replay. The test drained its outbox to zero pending records. The database sampled 79.6 MiB and 5.37% CPU, and Kafka sampled 307.5 MiB and 6.45% CPU. These are host-specific test snapshots. [Raw stage clocks, withdrawal measurements and replay counts](evidence/qualification.json) support review. Production p99, full-session load, analytical freshness and real predictive promotion remain open.
