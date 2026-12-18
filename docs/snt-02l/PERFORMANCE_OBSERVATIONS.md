# Performance observations

The actual pilot did not run. No live observations, timing pairs, throughput or backlog sample were collected. Receipt-to-decode/validation, SQL commit, outbox wait, Kafka acknowledgement, independent committed visibility, source age and end-to-end p50, p95, p99 and maximum are unavailable.

| Retained benchmark at 250 observations/s | SQL durability p99 | Combined SQL and independent Kafka visibility p99 |
| --- | ---: | ---: |
| Acceptance target | 250 ms | 250 ms |
| SNT-02R targeted | 163.5 ms | 296.8 ms |
| SNT-02R confirmation | 183.9 ms | 505.1 ms |
| Unchanged SNT-02 control on the same host | 135.2 ms | 313.0 ms |

Each focused SNT-02R candidate run reconciled 17,308 accepted logical IDs. The SQL objective passed in those two tests, and combined visibility missed in both. The cause remains unisolated. The target stays at 250 ms. No synthetic rerun was needed for this documentation and preflight pass. [Retained evidence and exact boundary](../snt-02r/VERIFICATION.md#capacity)

For a real pilot, record sample counts and timestamps at each boundary. Check the clocks for the application, PostgreSQL and independent Kafka observer, and report source age and observer delay separately. Report observation rate and backlog alongside percentiles. Any low-volume sample has its own rate and duration.
