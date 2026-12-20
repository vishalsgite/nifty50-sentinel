# VYT-E2E-01 Sentinel handoff

The audit starts from the published Sentinel synthetic engineering freeze. Retain the [original quantitative requirements](../snt-04r-05r/ORIGINAL_QUANTITATIVE_SPECIFICATION_TRACEABILITY.md), [consolidated requirement crosswalk](../snt-11a/REQUIREMENT_CROSSWALK.md), and [current implementation inventory](evidence/inventory.json). Discover consolidated platform requirements separately. Treat observed workspace heads as provenance for the read-only inspection, with compatibility claimed only at the documented pins.

## Interface and ownership map

| Boundary | Contract and storage | Evidence and configuration |
| --- | --- | --- |
| BSS to Sentinel | Existing BSS session authority, metadata and budget boundary. Sentinel uses its own fenced cash subscription and does not own broker credentials | [Pinned upstream interfaces](../project/UPSTREAM_REVISIONS.md), [preflight and release gates](../snt-02l/ACCEPTANCE_MATRIX.md) |
| Constituent, weights and calendar | Effective and known-at reference cuts under /api/v1/reference. Sentinel-owned reference, action and calendar evidence; exposure requires shares, IWF, compatible prices and divisor | [SNT-01 reference foundation](../snt-01/README.md), [SNT-07 authority and arithmetic](../snt-07/CONSOLIDATED_ACCEPTANCE_MATRIX.md) |
| Cash observation journal | Sentinel-owned PostgreSQL and TimescaleDB. Versioned market event keyed by security UUID on the configured sentinel.<owned prefix>.observation.v1 topic. Independent read_committed reconciliation by observation ID | [Market contract and schema](../snt-02/MARKET_CONTRACTS.md), [configuration](../snt-02/OPERATIONS.md) |
| Historical, technical, financial and independent index | /api/v1/history, /api/v1/technical and /api/v1/financial. Sentinel-owned SQL and witnessed model/calculation lineage. Qualified independent benchmark input is separate from reconstructed basket | [History](../snt-03/README.md), [technical](../snt-04/README.md), [financial](../snt-05/README.md), [durable calculation verification](../snt-04r-05r-c.3/CONSOLIDATED_ACCEPTANCE_MATRIX.md) |
| GMIE to Sentinel company intelligence | Existing HTTPS fixture integrations with separate v1 intelligence and v2 bounded context. Scoped grant, edition, expiry and withdrawal. Sentinel-owned durable receipt and authenticated /api/v1/company-intelligence projection | [GMIE lane qualification](../snt-06/TEST_EVIDENCE.md), [SNT-06R authority and clocks](../snt-06r/CONSOLIDATED_ACCEPTANCE_MATRIX.md) |
| Prospective inference | Default-disabled SNT11AR-SYNTHETIC-1 profile with a qualified 160-minute synthetic session, protected model registration, approval and witnessed cash plus independent benchmark. Sentinel-owned PostgreSQL records frozen inputs, forecasts, grants, compact scheduled decisions and outbox. The private warm Python worker performs inference over a trusted immutable cut | [Feature and clock contract](../snt-11a-r/README.md), [V29 accounting](MISSED_DECISIONS.md), [packaged run](evidence/closure.json) |
| Forecast reads | /api/private/v1/forecasts carries fixture submission, status, result, subject, explainability, readiness and authority actions. Subject and explanation reads retain model and source bindings | [Forecast serving](../snt-10a/CONSOLIDATED_ACCEPTANCE_MATRIX.md), [explanation and lifecycle](../snt-10b/CONSOLIDATED_ACCEPTANCE_MATRIX.md) |
| Sentinel to Lane C reference recipient | Recipient-authorized envelopes on configured sentinel.fixture.lane-c.<suffix>. Sentinel owns forecast/outbox SQL and Kafka publisher. The independent read_committed recipient owns separate durable custody and offsets | [Lane C mapping](../snt-10b/LANE_C_COMPATIBILITY.md), [runtime contract schema](../../src/main/resources/contracts/lane-c-v1.schema.json), [packaged evidence](evidence/closure.json) |

The Lane C validator and the independent reference consumer admit SYNTHETIC_PROSPECTIVE envelopes. The checked-in Lane C JSON Schema omits that classification in its enum. The package fixture establishes actual wire custody under the runtime validation and does not qualify the enum for a schema-only adopter. Reconcile the schema and prospective example against the consumer contract before actual adoption. Feature Engineering?s pinned topic and source registry also require a separately authorized change.

Workspace identities observed during this phase:

| Repository | Observed HEAD | Context |
| --- | --- | --- |
| MBDC | 2848f328398d19dd9c618e625675df09a1915b8c | Existing codex/bss-kite-session checkout |
| QFAE | 7031f001a1f75923cbd139f1b599b1cdd34fff54 | Read-only |
| BSS | 0e650e4fbe1fa72a6f28433f3ee3e44f31c89f40 | Read-only |
| GMIE | ef9d56e7c8077eb0b8c906c9539cf8ec5ccd2365 | Read-only |
| Feature Engineering | 9a1c90cee241f92a82e0e03fce9583ee37050ecd | Pinned downstream read-only comparison |

## Open qualification gates

| Gate | Audit evidence needed | Coordination |
| --- | --- | --- |
| Actual all-50 cash market | Effective cash instrument and token mappings, correct FULL semantics, exact accepted identities and sustained freshness | MBDC and BSS conventions, Sentinel-owned broker-free tests followed by an explicitly authorized live window |
| Independent NIFTY observation | Entitled independent index stream with compatible timestamps and basis, linked clock uncertainty and corrections | Source owner and MBDC source contract review |
| Reference and exposure | Entitled constituents, weight/share/IWF/divisor evidence, versioned effective calendar, special sessions, action continuity, reference correction and expiry | MBDC, QFAE and exchange/source authority owners |
| Historical and financial data | Non-display analytics, retention, storage and training rights, actual filing revisions, issuer identities and source-level reproducibility | QFAE and source owners |
| Actual GMIE | Pinned company and sector entitlement, production issuer mapping, scope, package interoperability, evidence clocks and lifecycle | GMIE; isolated synthetic wire evidence does not qualify production coverage |
| Real-market model compatibility | Bounded as-of sampling, real session definitions, target maturity, measured missingness and compatible registration using real entitled data | Sentinel, MBDC and QFAE where they supply compatible context |
| Predictive effectiveness | Untouched adequate real sessions, production-relevant baselines, paired calibration, independent assessment and promotion authorization | Sentinel research and downstream owner; no model promotion from synthetic evidence |
| Financial and GMIE predictors | Genuine point-in-time training and calibration, event/evidence deduplication and independent added value. Factual explanation remains independently gated | QFAE, GMIE and Sentinel |
| Actual Feature Engineering adoption | Owner-approved lane adapter, schema alignment, A/B/C clock joins, shared-input deduplication and real recipient custody | Feature Engineering after the separate audit decision |
| Acquisition and analytical freshness | Original 250 ms acquisition gate, separate 150 ms analytical stages, serving and independent custody timing under matched repeated evidence | Sentinel, MBDC, QFAE and platform operations where shared timing or source budgets apply |
| Full-session recovery and durability | Original repetitions, storage/broker fault domains and independently reconciled durable identities across acquisition, forecasts and custody | Sentinel, MBDC, BSS and platform operations |
| Production transport and deployment | TLS and ACLs, protected installer bindings, proven retention, owned infrastructure, clock and capacity, positive live allocation, manual owner-approved authentication and zero trading | BSS and platform operations alongside source and recipient owners |

The retained 469.2 ms combined p99 at 250 observations per second remains a measured failure against the 250 ms target. The [live-entry checklist](../snt-11a/INSTALLER_AND_SNT11B_ENTRY.md) retains its gates and stop conditions. Owner approval governs VYT-E2E-01 and any later Feature Engineering or live work.
