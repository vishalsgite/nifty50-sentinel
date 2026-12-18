# Sentinel system architecture

## Deployment

Build one independent Java 21 and Spring Boot application with separately scheduled workloads and independent configuration, BSS consumer, Kite socket, subscription state, database roles, migration history and publication namespace. Use PostgreSQL for reference, decisions and delivery ledger, with TimescaleDB hypertables for market and candle history when the available extension and benchmark support them. Use the established Kafka infrastructure for versioned lane C outbox delivery and existing Micrometer monitoring. A separate local Python research environment reads pinned, entitled data exports and writes signed or checksummed model manifests to a Sentinel-owned model registry. The runtime uses validated coefficient bundles and bounded Java inference first. A Java-compatible tree or ONNX artifact is conditional on portable feature semantics, runtime licensing, correctness and measured p99. No remote runtime inference dependency is needed in the initial design.

```mermaid
flowchart LR
    BSS["BSS · authenticated session metadata, credentials and socket claim"]
    K["Kite · independent equity and benchmark snapshot socket"]
    G["GMIE · entitled structured evidence"]
    R["Qualified reference and issuer filings"]
    H["Historical cash candle API"]
    subgraph SENT["Sentinel Java application"]
        T["Session and subscription control"]
        I["Bounded decode, mapping and admission"]
        A["Asynchronous reference, financial, history and GMIE adapters"]
        P["Incremental company state and minute cuts"]
        F["Bounded company and basket inference"]
        O["Revisioned outbox publication"]
    end
    J["Sentinel PostgreSQL / TimescaleDB evidence and outbox"]
    Q["Offline Python · versioned datasets and model registry"]
    C["Kafka · lane C"]
    S3["Service 3"]
    BSS --> T
    T --> K
    K --> I
    I --> J
    G --> A
    R --> A
    H --> A
    A --> J
    J --> P
    P --> F
    Q --> F
    J --> Q
    F --> J
    J --> O
    O --> C
    C --> S3
```

Physical infrastructure may be shared. Allocate separate database/schema owner, runtime writer, research read/export and retention roles, tablespaces or quotas, service network identity, secrets and ACLs. The default is a separately named database on an approved PostgreSQL/Timescale installation. Use dedicated Kafka topics and ACLs, application ID and consumer groups. Keep S1's installed schema/gateway and historical roles, QFAE's manifest and S4's systems independent. Reuse only scoped consumer contracts. Initial deployment needs no separate inference service, Redis serving dependency, Flink job, Iceberg catalogue, object-store pipeline or Rust decoder. Reassess an archive or dedicated worker after measured capacity/right constraints.

## Operational modules

| Module | Input, state and durable outputs |
| --- | --- |
| Constituent authority | Versioned manifests with issuer, security, listing, ISIN, segment/series, point-in-time issuer aliases, index membership, sector taxonomy, official weight/price/factor basis and provider token binding. Preserve source edition and digest, effective range, authority as-of, first receipt, durable visibility, supersedes and rights. Two incompatible valid editions enter conflict until resolved. Authority activation is transactional with a durable status/readiness change. |
| Session and subscriptions | Read BSS exact session metadata, validate binding and use a bounded cache. Claim one independent named consumer UUID, use its own transport epochs, charge pending/unclosed sockets, and reconcile desired vs dispatched vs observed FULL vs fresh per token. Handle connection liveness via heartbeat/frame clock and per-token quote/data freshness independently. |
| Live ingestion | Decode frame shapes and separate index/stock packet contracts. Normalize in fixed units, attach source bounds/observation timestamps and quality dispositions. Apply token mapping by effective period plus admissible known edition and generation/transport fence. Keep FIFO local ingest sequence per key and independent as-of order by source time plus stable ingress tie-break. |
| Durable admission | One SQL transaction records admitted snapshot/reject identity (within rights), quality, fenced position and affected outbox/reference pointers. Bounded batching by dwell and size. SQL commit is the authoritative admission. A visible receipt or witness establishes the later conservative knowledge boundary used by decisions. Recheck exact IDs after an ambiguous result. |
| History and corporate actions | Separate finite workers budget Kite REST and approved reference/issuer requests. Store vendor candles and caused revisions by original clock/basis. Attach parent evidence and completeness to adjustment factors and derived bars. Differentiate backfill and live observations during research and inference. |
| Financial and reference processing | Accept approved filing extracts and revision status, bitemporal facts, action links, paired cash flow/balance sheets and template selection. Expensive extraction, normalization and point-in-time training exports run outside market-data processing. |
| GMIE adapter | Bounded request/reply worker handles audience, plan, timestamp/rights/revision predicates and expected scope. Records consumer receipt, durable boundary, evidence fingerprints, expiry and missingness. Market tick processing reads only qualified local/as-of state. |
| Company state and basket state | Fixed-size per-company rings, a single ordered writer per keyed lane, explicitly versioned accumulators and stage watermarks. Compute fast updates incrementally and cross-sectional summaries at the decision cadence. Pin a coherent journal prefix, authorized reference edition and in-memory aggregate snapshot per cut. Mark partial coverage and gaps. |
| Forecast, calibration and outcomes | Per-horizon immutable bundles with declared source profile, feature schema and calibrator. Forecast from a pinned cut, run joint basket evaluation and bounded explanations, then write forecast/outbox transaction. Outcome job matures labels later with revisioned evidence. Model evaluation and candidate training are offline. |
| Publishing | Outbox enumerates ordered logical revisions. Retry independently of acquisition and apply receiver idempotence. Topic recreation, category/schema incompatibility or consumer clock beyond deadline withholds usability. Preserve tombstone/retraction as distinct logical events where authorized. |

### Acquisition state, buffering and replay

```mermaid
sequenceDiagram
    participant EX as NSE via Kite
    participant WS as Sentinel transport
    participant DB as Journal and outbox
    participant EV as Decision engine
    participant KB as Kafka
    participant S3 as Service 3 reader
    EX->>WS: Binary snapshot with provider clock
    WS->>WS: Fence, order, decode, map, classify
    WS->>DB: Commit bounded batch and dispositions
    DB-->>EV: Visible prefix and authority revision
    EV->>EV: Freeze immutable cut and evaluate
    EV->>DB: Commit decision, revisions and outbox atomically
    DB->>KB: Publish stable IDs from outbox
    KB->>S3: Read committed if ACL and schema match
    S3->>S3: Prove local availability before consumer cutoff
```

- Use `installationId + processEpoch + transportEpoch + frameSequence + packetIndex` for locally observed raw coordinates, and version them by binding, provider and security. Provider input has no complete event sequence. A persisted coordinate is idempotent across local replay. A new real delivery after reconnect gets a new coordinate and an explicit duplicate/disposition check. Fingerprint economic fields separately, including both source clocks, depth and quantity, and suppress only qualified adjacent identical observations within the declared policy. Keep A–B–A and preserving distinct same-second changes. An accepted observation identity and its quote arrival are explicit even when a downstream aggregate filters a duplicate.
- When bounded live queues cannot admit, mark the gap interval and trigger feed/backpressure policy. A local bounded durable retry spool is optional after SNT-02. If enabled, separate spooled/unadmitted from journal-committed, frame records with checksums and complete-write markers, call force/flush according to the demonstrated failure domain, cap space, replay idempotently, and remove files only after matching journal commits. Rights must explicitly allow the spool class. Handle an unknown last edge after a crash as an open gap. A source heartbeat, local spool and historical candles cannot recover snapshots never observed.
- A data writer lease is owned by Sentinel and fenced with a monotonically allocated epoch and exact process ownership. Every admission, decision commit and outbox claim verifies the active fence. An old process that loses the fence cannot publish or label observations as current. Coordinate process takeover with BSS physical socket closure and the retained BSS claim. Timeout only signals suspicion.
- Group rolling and live state around a checkpoint with journal coordinates, active data/feature version, reference edition, ordering rules and hash. After restart validate configuration/source identity, restore that checkpoint and replay the exact suffix. Durable DB cursor and Kafka partition offsets serve different purposes. Projectors can use a published broker position, but decision state uses the Sentinel journal prefix. A Kafka loss or new topic ID is an operator-visible incident and recovery from the authorized outbox is audited with the same stable logical IDs. Consumers deduplicate across delivery attempts.
- With rights, store source evidence in typed rows and separate precision-qualified clocks from high-resolution processing timings. Use fixed scale/decimal for price/accounting/weights, integer shares in rail-checked bounds, and float64 for approved calculations with finite checks. Preserve timestamp lower/upper bounds and source precision, using seconds/nanos pairs where necessary and UTC microsecond indexes only as conservative prefilters. Original source availability must survive compaction. The event log, correction ledger, outbox tables and model tables retain their distinct business identities.
- A full candle window is defined for the provider data and observed input dispositions. Missing book snapshots remain missing. Use valid ordered LTP changes and cumulative traded-volume deltas with a proven start/reset baseline. If a gap crosses a boundary, flag its volume distribution as uncertain. Only a qualified source may supply a separate historical edition. Cascade late corrections to affected base/successor/rollup buckets, preserving original decisions and recording revised market history.

## Scheduling and serving

Bound one purpose per queue, reserve DB/pool capacity for live decisions, outbox and health, and isolate backfills from live capacity. Start with per-observation decode, checks and local incremental state under light compute. Freeze one minute cut across all horizons and the basket. A horizon can issue only while its validity window still permits downstream use. Warm live-only features after session/generation changes and after gaps as their definitions require. Trigger slow document refresh by filing schedule or authorized evidence, and schedule corporate actions, reference integration and GMIE polling on independent rate-limited workers. Never derive data freshness from HTTP arrival alone. Estimated GPU/cluster needs are deferred pending measurements.

Each model bundle binds `modelVersion`, target/feature/calibration versions, expected source family, missingness policy, replay/provenance manifest, entitlement summary, resource ceilings and golden outputs. Load a compatible model after checksum/signature validation and bounded warmup. Switch atomically at a decision boundary. Fail closed on mismatches, expire old outputs, and allow rollback to an eligible prior bundle. A healthy service can serve `ABSTAINED` with a reason when data are old, rights expire or a model is withheld.

## Runtime control and measurement

Use health/readiness checks for bound infrastructure, admission, first evidence and forecast eligibility. Record state transition for BSS authority, lease, charged/active sockets, first FULL by token from cohort diagnostics, journal/outbox age, oldest input clocks, reference effective changes, completeness ratios, per-stage latency/error percentiles, replay counts, open gaps, reduction to fallback, expired bundle and rights revocations. Per-security drill-down is an authorized diagnostic, while Micrometer tags are bounded by dimensions such as stage, source and reason. Keep secrets, tokenized URLs and raw restricted inputs out of traces, DLQs intended for exports and metric labels. [Experiment plan](PERFORMANCE_AND_CAPACITY_PLAN.md) · [Rights and deployment gates](ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md).
