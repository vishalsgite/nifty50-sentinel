# SNT-02 execution checkpoint

The starting commit is `cd3e45ae259b2ae9ae6f18e1eb138b8d37886231` on private `main`. The permanent checkout was clean and matched GitHub. Implementation is staged in an independent writable checkout. Owner-approved live activation is outside this execution. Container resources must carry the Sentinel SNT-02 verification label and use disposable data.

| Checkpoint | Evidence |
| --- | --- |
| Baseline and authority review | SNT-01 handoff, reference store and tests, SNT-00 architecture, rights and capacity plan, BSS application and compatibility pins, S1 acquisition and failure reports, QFAE timing and revision references. |
| Architecture decision | Sentinel PostgreSQL is the normalized journal and outbox authority. Kafka publication can be replayed after commit, with a stable logical observation ID. Pending or uncertain broker transports remain charged against BSS allocation. |
| Protocol source | Independently encoded tests will exercise the 184-byte NSE equity FULL field map. Official documentation distinguishes the index packet and private text stream. |
| Unit and protocol checks | Clean Maven verification passed 68 cases with zero failures, errors or skips after the final approved guard and calendar changes. The independent TLS BSS test used a disposable trust context. |
| PostgreSQL and Kafka durability | The seven plain PostgreSQL cases and a separately run whole-gateway hard-stop case passed. On TimescaleDB 2.31.0, all 20 targeted cases passed. The compound pause restored exactly ten IDs after two intake retry batches. |
| Capacity | Five measured windows passed exact reconciliation. The 250/s preliminary objective measured p99 78.2 ms to SQL and 136.1 ms to combined visibility. The full stage and resource ledger is under this documentation's evidence directory. |
| Packaging and guard | Non-root Docker runtime, V1–V4 migration and readiness/liveness tested with acquisition disabled. Guardian Review withheld removal of the existing live guard. |
| Persistent evidence | Native command logs and test XML were retained outside the checkout in the dedicated SNT-02 QA workspace. Public-facing docs contain synthetic summaries only. |

Survey and fixture qualification are tracked separately from measured real-market evidence. [SNT-01 handoff](../snt-01/SNT_02_HANDOFF.md) [Kite WebSocket protocol](https://kite.trade/docs/connect/v3/websocket/).
