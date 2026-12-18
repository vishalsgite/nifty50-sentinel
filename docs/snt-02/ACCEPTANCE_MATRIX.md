# SNT-02 requirement-level acceptance

Statuses are scoped to the synthetic evidence unless qualified otherwise. [Actual qualification and workloads](QUALIFICATION.md) [Live authorization and SNT-03 handoff](HANDOFF.md).

| SNT-02 requirement | Status | Evidence or remaining condition |
| --- | --- | --- |
| 1 · Own the acquisition and processing path | PASS | Provider-neutral gateway, NSE equity decoder, SNT-01 scope, SQL-first journal, versioned Kafka and recoverable candle inputs exercised independently. |
| 1 · Deployable real startup composition | PARTIAL | Adapter implementations and guarded executable present. The existing live guard was preserved after review denied changing it. Composition requires separate authorization. |
| 2 · Starting revision, read-only upstream, persistent checkpoints | PASS | Verified `cd3e45ae259b2ae9ae6f18e1eb138b8d37886231`. Preserved research tree, SNT-01 evidence and migrations. Retained failed and successful QA logs and published measurements. |
| 3 · Independence from S1/S2 | PASS | Acquisition fixtures use Sentinel-owned loopback database/Kafka and synthetic transport. S1/S2 are pinned references. Future GMIE work stays separate. |
| 4 · Pinned references and known durability failures | PASS | BSS exact contract and S1/QFAE patterns, including KI-68, hard-stop tail gap, closure, revision and circular reconstruction limits. [Platform reuse](BSS_AND_REUSE.md). |
| 5 · BSS consumer, scoped credentials, generation safety and claims | PASS | Exact HTTPS consumer endpoints, expected API key and scope, bounded cache, permit before upgrade, one exact release and denied/ambiguous transitions. Fixture/TLS-tested. |
| 5 · Real shared coexistence and current allocation | BLOCKED | Real BSS consumer grant, TLS, continued session usability, positive Sentinel socket allocation and shared account plan are owner-controlled prerequisites. |
| 6 · Independent transport lifecycle | PASS | BSS-driven reconnect, charged pending and uncertain outcomes, budget-limited retries, stale gate, safe late close and bounded data. Synthetic provider tested. |
| 6 · Real transport startup and venue delivery | BLOCKED | Actual Kite WebSocket startup, delivery and account concurrency require a separate activation and live evidence. |
| 7 · Current roster projection, all-50 and weights | PASS | 50 separately mapped synthetic securities, dispatched/first observed/fresh distinctions, suspend/remove/change/unknown outcomes. Weight quality remains separate from access eligibility. |
| 8 · Broker FULL cash normalization | PASS | All applicable 184-byte fields, distinct clocks, zero prices/timestamps and invalid book shapes, out-of-scope denial and mixed/truncated frame cases. |
| 9 · Identity, deduplication, ordering and state bounds | PASS | Deterministic receipt IDs, durable adjacent all-field fingerprint, exact repeats, A–B–A, chronological late reconstruction and no inferred exchange sequence. |
| 10 · Durability and recovery | PASS | Atomic PostgreSQL acceptance plus outbox before Kafka, full cross-system acknowledgement, owned fences and no distributed exactly-once claim. Bounded backpressure and unresolved precommit-input boundary explicit. |
| 11 · PostgreSQL/TimescaleDB, Kafka and retention schema | PASS | Additive V3/V4, timed/indexed hypertable compatibility when provisioned, namespaced key and schema, normalized-vs-raw handling and expiry fields. |
| 11 · Production physical retention and replication | BLOCKED | Approved license, recipient ACLs, purge/backup proof and deployment replication/sync policy remain real release prerequisites. |
| 12 · Session calendar correctness | PASS | Independently hash-bound synthetic calendar, local date zone, known-at periods, continuous, pre-open, auction, holiday and unknown phases. Real schedule authority remains independent. |
| 12 · Official market sessions for real activation | BLOCKED | Authoritative date-specific calendar and applicable session/restatement evidence required. |
| 13 · Basic candles and corrections | PASS | 1/5/15 minute controlled reconstruction, append-only revision chain, late change in all enclosing bars, and explicit missing/exact-volume distinction. |
| 13 · Historical adjustment and production scheduling/publication | NOT APPLICABLE | Historical and action-adjusted datasets and a production periodic candle release have separate release scope. |
| 14 · Installer readiness and externally managed settings | PASS | Typed settings, explicit live safeguards, migration/runtime roles, ownership/secret/retention manifest, reproducible verifier and private status. Control center remains outside implementation. |
| 15 · Recovery and independence fault verification | PASS | Exact synthetic BSS/transport and database cases, hard post-Kafka/pre-mark publisher stop, whole-gateway stop and fenced replacement, actual database deadlock, and compound dependency pauses. S1/S2 services absent from the fixture. |
| 16 · Five measured workload rates and initial 250/sec objective | PASS | 50/100/250/500/1,000 fixture rates with offered input ledger and paired visibility. At 250/sec, p99 78.2 ms to SQL, 136.1 ms to both. At burst peak combined p99 295.7 ms. |
| 16 · Full-session soak and real S1 concurrency | BLOCKED | Requested short trials are complete. The SNT-00 full-session repeated envelope and actual co-resident live release qualification remain unproven. |
| 17 · Owner-authorized live prerequisites | BLOCKED | Real activation needs documented evidence and separate approval. No live auth/acquisition started. |
| 18 · Additive documentation and publication | PASS | Original SNT-00 and SNT-01 evidence retained. Updated private repo through the normal workflow and checked local/remote revision equality. |
| 19 · Scope, safety and zero trading | PASS | No upstream writes, real market scopes, duplicate authentication, trust changes, paid acquisition or trading. |
| 20 · Final evidence and handoff | PASS | Engineering evidence, explicit blockers and owner pilot prerequisites documented. |

**SNT-02 PARTIALLY VERIFIED — SPECIFIC REMEDIATION REQUIRED**. The remaining SNT-02 implementation separation is an authorized live startup composition. The current executable keeps acquisition disabled while delivering the verified broker-free acquisition components.
