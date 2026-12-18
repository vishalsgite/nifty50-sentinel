# SNT-02R requirement-level acceptance

**SNT-02R PARTIALLY VERIFIED — SPECIFIC GAPS REMAIN**

The production package has a default-disabled, owner-bound activation path. Engineering verification used the packaged runtime with isolated synthetic adapters and a local database/topic. The combined SQL/Kafka visibility gate missed in both current 250/sec trials. Live operation remains gated on real authority, rights, infrastructure and separate approval. [Pilot runbook](LIVE_PILOT_RUNBOOK.md)

`PASS` records positive evidence for the stated scope. `PARTIAL` separates completed aspects from a remaining qualification in the same row. `BLOCKED` identifies a prerequisite outside the verified scope. `FAIL` applies to a failed acceptance criterion. `NOT APPLICABLE` records work outside the relevant release boundary. The preserved prior [SNT-02 matrix](../snt-02/ACCEPTANCE_MATRIX.md) and [SNT-02R evidence](VERIFICATION.md) describe the separate executions.

## Original SNT-02 requirement cross-check

| Original requirement | Current status | Verified scope and remaining condition |
| --- | --- | --- |
| 1 · Independent cash acquisition and processing | PASS | Packaged acquisition composes local gateway, reference, SQL and Kafka. Positive fixtures cover two 50-member generations. |
| 1 · Deployable real acquisition | PARTIAL | The prior unconditional guard is now a signed, fail-closed bootstrap under owner authorization for code. Actual connections remain a separate pilot. |
| 2 · Baseline, checkpoint and evidence retention | PASS | Reviewed published `9ea61d708d5eac7bcf49ee5442acfdd7dd1a1bbb` and SNT-01 handoff. SNT-00, SNT-01, SNT-02 evidence and applied SQL migrations remain intact. Targeted reruns retained. |
| 3 · Independent architecture | PASS | Sentinel owns its runtime, source normalization, persistence and publication. No S1/S2 clients, storage, topics or runtime dependencies. BSS session interface remains the sole broker-session dependency. GMIE integration is a future phase. |
| 4 · Pinned source and S1 failures | PASS | Existing BSS/S1/S2 source pins and technical reuse ledger apply. SNT-02R changed Sentinel only and explicitly preserved upstream defect qualifications. [Reuse evidence](../snt-02/BSS_AND_REUSE.md) |
| 5 · BSS scope, TLS, generation and allocation | PASS | Pinned v1 consumer, matching generation/credential, positive process claim before socket, exact release, and uncertain-charge fence verified in the existing adapter tests plus packaged fixture. |
| 5 · Real consumer, trust, allocation and S1 coexistence | BLOCKED | Verify owner-approved real non-mock BSS endpoint/identity, session, positive allocation and shared budget, then collect coexistence evidence under separate approval. |
| 6 · Independent FULL transport lifecycle | PASS | Isolation retains recovery, stale receipt and generation handling, known/uncertain closure and safe drain. Startup without proof or failure to upgrade is covered. |
| 6 · Actual venue delivery or hard terminal live closure | BLOCKED | Separate authorizations required for actual WSS, long-running delivery and venue/quota measurements. |
| 7 · All-50 membership, mapping and coverage | PASS | Qualified fixture, scope and generation ledger preserved. BSS command dispatch and first-observed/fresh evidence remain separate. Covered weight is reported only when qualified. |
| 7 · Current real cohort and reconciliation | BLOCKED | Owner must supply authorized effective Nifty Indices, NSE security master, Kite mapping and qualified calendar. Weight/divisor remains a basket gate. |
| 8 · FULL cash decoding and normalization | PASS | Retained and retested 184-byte field and mixed-frame contracts with price and time precision, cash scope and explicit missing values. |
| 9 · Identity, complete-field dedup and deterministic ordering | PASS | Stable delivery evidence and bounded adjacent field fingerprint. Late and out-of-order receipt remains evidence, subject to provider time resolution. |
| 10 · SQL durability, publication and recovery | PASS | Atomic receipt/observation/outbox, same-ID replays, exact set reconciliation, fenced lease, bounded launch replay, and typed accounting in exercised scope. |
| 10 · Physical or independent infrastructure failure domains | BLOCKED | RF=1 lab and process-stop results establish no production power-loss, remote failover or multi-replica RPO. Uncommitted input can be lost. |
| 11 · Timescale/PostgreSQL and Kafka contract | PASS | The V1–V4 history, V3 compatibility, SQL roles, event schema and topic key remain in force. No schema migration changed in SNT-02R. |
| 11 · Real retention, TLS Kafka/SQL profile and purge | BLOCKED | Verify owner rights and production replication/ACLs, volumes, retention/purge and backup evidence, including the deployed roles and target infrastructure. |
| 12 · Calendar phases and evidence | PASS | Retained synthetic phase tests. Guard requires a signed interval wholly within a qualified common continuous window and calendar evidence expiry. Nominal schedule is insufficient for real activation. |
| 12 · Actual date-specific exchange authority | BLOCKED | Applicable NSE cash schedule/rules and any special/auction/closure changes must be supplied and reconciled. |
| 13 · Candle formulas, corrections and lineage | PASS | Local 1/5/15-minute snapshot reconstruction and late correction propagation for all three periods on a causal cut. Unknown exact volume remains null. |
| 13 · Production periodic candle release and historical price adjustment | NOT APPLICABLE | Runtime-owned local materializer is available. Scheduled candle serving and historical adjusted data have separate scope. |
| 14 · Installer-ready configuration | PASS | Additive manifest, approval schema and configuration, runtime vs migration roles, verification points, health and shutdown procedure. |
| 14 · Production Installer or actual provisioning | NOT APPLICABLE | Control Center/Installer remain future work. Deploying the actual approved roles/volumes/topics is a separate pilot preflight prerequisite. |
| 15 · Recovery and independence fault matrix | PASS | Preserved isolated SNT-02 cases with targeted new failure reproductions and packaged retry/rotation/shutdown verification. |
| 16 · Five synthetic workload rates and SQL durability target | PASS | Prior evidence retained. Both targeted 250/sec candidate trials reconciled 17,308 IDs and met 250 ms SQL p99. |
| 16 · Combined 250/sec visibility target on SNT-02R | FAIL | Both candidate trials exceeded 250 ms p99 (296.8 ms and 505.1 ms). The same-host unchanged baseline control also missed at 313.0 ms. |
| 16 · Actual throughput, soak and independent shared account | BLOCKED | Full-session production capacity, outage domain results, real venue freshness and permitted S1 co-residence require separate evidence. |
| 17 · Pilot preflight and owner approval | BLOCKED | Owner must produce the rights, artifacts, production preflight and separate deployment authorization. This phase had no broker contact or trading. |
| 18 · Documentation and publication | PASS | Additive review, test summaries, runbook and updated phase tracker. Pilot evidence and secrets stay outside Git. |
| 19 · Scope and safety | PASS | No upstream modifications or runtime S1/S2 use. No live/authentication, market-data purchase, real market retention, trading or SNT-03. |
| 20 · Final evidence and handoff | PASS | Current dispositions, operational decisions and SNT-03 entry documented. |

## SNT-02R closure

| SNT-02R request | Status | Result |
| --- | --- | --- |
| 1 · Recover accepted baseline and review gaps | PASS | Source and published QA records checked, original qualification matrix reconciled above. |
| 2 · Live wiring restriction and normal approval | PASS | Previous review outcome respected. Owner authorized guarded code and isolated fixture runs. Conditional composition preserves disabled default and the separate signed real approval. |
| 3 · Completed packaged boundary | PASS | Sealed runtime fixture, two generations, pre-start replay, negative activation and confirmed releases. Physical venue behavior retains its separate gate. |
| 4 · Independent architecture | PASS | No S1/S2 service, database or market-topic inputs in packaged execution. |
| 5 · Durability and recovery review | PASS | Reproduced and addressed lifecycle/accounting and queued recovery failures. Verified process-stop boundary and logical/physical replay scope. |
| 6 · Candle review | PASS | Revised base bars and enclosing bars with exact source identity evidence. Exact traded volume unavailable from the current snapshot contract. |
| 7 · Authoritative real-roster preparation | PARTIAL | Import and independent reconciliation spec ready. All real input licenses and artifacts await the owner or licensed custodian. |
| 8 · Concurrent BSS/S1 plan | PARTIAL | Pinned contract, deployment metadata, shared allocation/budget plan and synthetic coexistence evidence. Real shared BSS session and authorized positive allocation remain unavailable to this phase. |
| 9 · Deployment and Installer readiness | PARTIAL | Manifest/probe and isolated package verification complete. Production roles, Kafka ACLs/replication, backup/retention and end-to-end startup are preflight gates. |
| 10 · Prior and targeted performance | PARTIAL | All retained rates and targeted exact reconciliations are documented. Combined 250/sec p99 remains a failed gate in current trials. |
| 11 · Separate live pilot runbook | PASS | All fifteen checks specified with retained closure, authorization, measurement and evidence boundaries. |
| 12 · Docs and handoff | PASS | Evidence, current matrix, blockers, runbook, tracker and later-phase prerequisites published in Sentinel. |
