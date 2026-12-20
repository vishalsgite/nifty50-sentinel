# Bounded capacity and timing

One run used the sealed acquisition workload with technical, financial and history processing, five eight-second rate windows, distinct loopback TimescaleDB and Kafka resources, and the original independent observation check. A separate isolated operational fixture was on the same host during its scheduled wait. Measurements are host-specific and include queue, database and broker effects. They do not represent a full-session or representative rolling forecast workload.

| Offered per second | Scheduled observations | Unique accepted | Scheduled duplicates | Receipt to SQL p99 | Receipt to independent SQL and Kafka p99 | Market drain |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 50 | 400 | 370 | 30 | 259.4 ms | 584.2 ms | 82 ms |
| 100 | 800 | 739 | 61 | 182.7 ms | 410.3 ms | 139 ms |
| 250 | 2,000 | 1,847 | 153 | 311.6 ms | 469.2 ms | 131 ms |
| 500 | 4,000 | 3,693 | 307 | 421.1 ms | 754.2 ms | 137 ms |
| 1,000 | 8,000 | 7,385 | 615 | 1102.0 ms | 2723.3 ms | 1670 ms |

All 15,200 scheduled offers reconciled. Every accepted identity was observed by the independent Kafka observer. The short 250/s window missed the original 250 ms combined threshold. Stage measurements show normalization p99 below 6 ms while SQL receipt, transaction tail and publication time all contribute in different regimes. At 1,000/s the observed publication backlog peaked at 2,462 and SQL-to-Kafka acknowledgement p99 reached 2.38 s. These paired metrics identify where additional evidence is needed. Subtracting one percentile from another would not attribute latency to a stage.

The integrated operational fixture measures observed basket publication and projection assembly after the durable witness. Intended forecasts without compatible inputs are all terminal withheld and produce no Python or operational Kafka publication latency. The separate prequalified proof-bearing fixture measures Python inference, validation, SQL, outbox and independent custody on its own genuinely fresh submissions. None of those numbers establishes rolling acquisition-to-forecast latency.

## Supervised workload still required

Preserve the [original performance contract](../snt-00/PERFORMANCE_AND_CAPACITY_PLAN.md). Plan three 22,500-second trials at 250/s with isolated concurrent background work, three 3,600-second stress trials at 500/s, and ten 30-second bursts at 1,000/s over a 250/s baseline with five-minute spacing. Instrument independent SQL and Kafka custody, eligibility before decision, process and dependency generations, clock uncertainty, resources, and exact drain and error populations. Align each run to an approved session calendar and grants, and retain failed windows. The existing driver bounds a single sustained interval to 420 seconds. Extending the harness across a full session without changing fixture rights or its clock semantics and securing a supervised execution window both remain prerequisites.

The original 150 ms incremental and full-cut analytical gates, 100 ms inference, 500 ms outbox-to-independent-read, and decision-to-eligible receipt p99 at most 1 s remain unqualified. The originally registered peak drain and failure-domain exercises remain open.
