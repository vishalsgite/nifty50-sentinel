# Independent market data architecture

```mermaid
flowchart LR
  B["BSS consumer status, exact credentials and socket claim"]
  R["Sentinel effective reference and calendar editions"]
  W["Gateway supervisor and its own broker transport"]
  N["Bounded binary frame intake and normalization"]
  J[("Sentinel PostgreSQL journal, receipt, tail and outbox")]
  K["Sentinel Kafka topic and independent observer"]
  C["Candle reconstruction and immutable revisions"]
  B --> W
  R --> W
  W --> N --> J
  J --> K
  J --> C
```

The production adapter classes use the published BSS consumer protocol and the documented Kite WebSocket protocol. The gateway, normalizer, journal, transactional Kafka publisher and candle reconstructor are independently owned by Sentinel. The executable baseline validates configuration and exposes protected acquisition status with activation disabled. In qualification the identical gateway and journal code receive synthetic BSS and broker fixtures and publish to isolated Kafka. The host review withheld replacing the legacy live-enablement guard. Live startup composition and actual credentials are outside this qualification.

## State and handoff

- The control loop polls exact BSS consumer status and builds an immutable effective roster. All BSS authentication and reference work stays off the receive path. The controller obtains an exact process claim and verifies its positive socket budget before it creates a transport epoch. A separate Sentinel SQL owner and monotone process epoch constrain all database admissions even after process replacement.
- Pending, open and previously uncertain transports remain charged until an explicit no-upgrade outcome or a valid peer close proves it safe to free the slot. Local close-send, timeout, socket error and abort carry no such proof. A late successful handshake on a retired epoch is closed without subscribing. A separately allocated spare may enable recovery while the old charge is retained.
- The effective roster supplies independent identity, reference edition and evidence. A revoked/expired generation stops admission. Same-scope additions and removals are reconciled using desired, authorized, dispatched and observed sets. Reuse of a token for a different security/listing rotates the socket. Suspended listings stay in the expected denominator while they remain outside desired active subscriptions. Unknown/ambiguous authorization stops the cohort. Weight availability does not authorize securities and weight absence does not prohibit a qualified acquisition cohort.
- Frames are bounded, and the receive path assigns local monotone frame positions. One worker normalizes and commits bounded batches. An overflow is a typed gap and stops that transport rather than silently dropping a tail. PostgreSQL retries use the same deterministic IDs and recognize existing receipts after commit ambiguity. Unacknowledged in-memory inputs remain at risk in a hard stop. There is no pre-admission disk spool. Lost snapshots that were never durable cannot be reconstructed from Kafka.
- A commit atomically installs every accepted observation, its receipt and fingerprint tail, and its Kafka obligation. A stable Kafka transactional producer ID fences obsolete publishers. Each transaction uses durable broker acknowledgements, then separately records partition, offset and time in SQL. A new owner may republish an acknowledged broker record after an ambiguous SQL mark. Consumers must compare exact observation IDs for logical idempotence. On an authorized replay after detected journal/Kafka divergence, explicit still-retained IDs are re-enqueued and their replay counts advance.
- Live data and fixtures have distinct scopes and dedicated Kafka topic requirements. Typed rejected records store only coordinates, disposition and reason; the payload remains limited to normalized accepted fields. Source rights bound SQL and publication eligibility. Real physical retention, backups and topic policy require owner-approved infrastructure evidence.

| Durability boundary | Witness |
| --- | --- |
| Local receipt | Time and sequence of completed binary message at the callback. No acceptance guarantee. |
| Validation | Scope/fence, binary shape, token mapping, source clocks, and normalization. Deduplication eligibility is decided against the durable current tail. |
| Durable SQL admission | Successful PostgreSQL commit with accepted observation and outbox under the current scope owner. Record eligibility only after this boundary. |
| SQL durability observed | First outbox SQL read of a committed row, durably stamped from the database clock. Preserved across identical replays. |
| Kafka transaction acknowledged | The idempotent producer receives successful commit and record metadata. Per-key records use the security UUID. |
| Full cross-system obligation | Matching acknowledgement persisted in SQL. Qualification independently reads Kafka with `read_committed` and reconciles IDs to SQL. |

This order makes Kafka-only accepted records structurally ineligible. It does not guarantee that a Kafka replica survives storage loss. Use appropriate replication, in-sync replicas, durable WAL and topic/backup retention for the real failure domain. When a Kafka tail is lost and SQL remains entitled and durable, reconcile and replay exact retained IDs. Keep an externally fenced recovery boundary for the process claim and broker slot. [SNT-00 durability design](../snt-00/SYSTEM_ARCHITECTURE.md) [Kafka producer configuration](https://kafka.apache.org/43/configuration/producer-configs/).
