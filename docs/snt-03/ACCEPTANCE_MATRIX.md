# SNT-03 acceptance matrix

Dispositions apply to the scope stated in each row. Broker-free acceptance does not qualify external providers, current live operations or onward data rights.

| Requirement | Disposition | Evidence |
| --- | --- | --- |
| Local and private-published entry baseline | PASS | Clean and equal at `3c5a544d7b0ea8a356f39f7bf5230f92ea59baac`. SNT-00 through SNT-02L reports preserved. |
| Architectural independence | PASS | Sentinel runs on owned isolated SQL and local HTTP. No S1/S2 runtime services, topic or data dependency. |
| Provider capability and parameter catalogue | PASS | Documented fields, intervals, request and rate limits, rights and blind spots. Actual availability or terms remain separate. |
| Historical provider abstraction and configurable windows | PASS | Driver interface, local Kite-wire fixture, all four interval names, bounded half-open split, closed date handling. |
| Exact historical identity and membership | PASS | Real reference import and queried cuts cover former member, removal, symbol rename, suspension, token change and old token reuse by a different security. |
| Durable jobs and priorities | PASS | Full/incremental overlap, repair skip, explicit reconcile, debounced shared leases, restart, persisted due time and cancellation. |
| Actual BSS and account-wide REST enforcement | BLOCKED | Pinned contract supplies credential metadata and exact generation but lacks a shared historical REST-budget token. No real activation. |
| Fixture rate limiting and generation | PASS | Bounds and shared SQL permit, weighted retry delay, Retry-After, response timeout and stale replacement/expiry tests. |
| OHLCV and quality semantics | PASS | Range and precision tests, zero volume, malformed values, sparse, repeated, conflicting and out-of-order source rows. |
| Corporate-action mathematics | PASS | Independent split, reverse split, bonus and adjacent cash dividend examples. |
| Complex restructuring and unknown/pre-adjusted source basis | PASS | Typed withholding for rights, mergers, demergers, successor, unknown basis and double adjustment paths. |
| Entitled real corporate action and raw-basis evidence | BLOCKED | Provider/date rights, effective terms, adjustment basis and former-member examples need owner-authorized acquisition. |
| Point-in-time leakage prevention | PASS | Exclusive SQL knowledge cuts, separate commit witness, older revision retained, future-effective and later action corrections excluded. |
| Market calendar | PASS | Dated fixture regular, special with break, explicit holiday, partial and closed/unavailable classification. Actual exchange calendar and disruptions require entitled qualification. |
| Historical and live comparison | PASS | Pinned source revisions, exact compatible-price comparisons, partial-volume treatment, explicit timestamp and price-basis mismatch. |
| Persistence and fault recovery | PASS | V1–V5 on isolated PostgreSQL, real deadlock and terminated connection, exact checkpoint commit after retry, restart and no partial durable results. |
| Historical Kafka events and archive infrastructure | NOT APPLICABLE | Versioned bounded SQL/API only. Existing live Kafka topics stay separate. |
| Downstream and installer contract | PASS | Versioned scoped routes, typed bounds, ownership, rights, credential and calendar mount inventory. |
| Performance and concurrent fixture | PASS | All-50 month and year shapes, exact identity reconciliation and independent fixture live journal/Kafka scope. No claim about the 250/s live release gate. |
| Multi-year and operational peak capacity | PARTIAL | 365-day/260 daily-session shape measured. Longer volumes and storage are projections. |
| Actual historical broker operation and retention | BLOCKED | External activation off. Account budget, source rights, terms, availability, shared trust and distinct live qualification remain mandatory. |
| Trading and upstream changes | PASS | No actual broker API or trading operations, authentic credentials, or upstream changes in SNT-03. |
| SNT-02L and full live session | BLOCKED | Retain the separate SNT-02L blockers. |
| SNT-02R combined visibility at 250/s | FAIL | Retained 296.8 ms and 505.1 ms p99 against 250 ms. Carry that result and gate forward. |
| SNT-04 isolated technical fixture entry | PASS | Versioned inputs, pinned references, explicit cuts, supported basis, coverage and independent oracles available. Separate authorization is required to start. |

[Verification](VERIFICATION.md) · [Measured workload](PERFORMANCE.md) · [SNT-04 entry](SNT_04_HANDOFF.md)
