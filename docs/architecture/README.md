# Sentinel architecture index

| Concern | Design reference |
| --- | --- |
| SNT-06R synthetic intelligence | [Durable request and authority](../snt-06r/GMIE_DURABLE_INTEGRATION.md) and [company revisions](../snt-06r/COMPANY_INTELLIGENCE_STATE.md) |
| SNT-06 isolated GMIE consumer | [Fixture-only architecture and data flow](../snt-06/ARCHITECTURE_AND_DATA_FLOW.md) |
| C.3 technical and financial state | [LIVE checkpoint](../snt-04r-05r-c.3/TECHNICAL_STATE_AND_RECOVERY.md) and [PRICE reuse](../snt-04r-05r-c.3/PREPARED_FINANCIAL_STATE.md) |
| C.2 analytical execution lanes and grant-instance witnessing | [Operational execution](../snt-04r-05r-c.2/OPERATIONAL_EXECUTION_ARCHITECTURE.md) |
| SNT-02R packaged activation and operations | [Owner-bound startup, environment and fencing](../snt-02r/ACTIVATION_AND_INSTALLER.md) · [Recovery, candles and evidence](../snt-02r/VERIFICATION.md) |
| SNT-02 independent acquisition architecture | [Gateway, journal and publication](../snt-02/ARCHITECTURE.md) · [Market and candle contracts](../snt-02/MARKET_CONTRACTS.md) |
| SNT-01 reference runtime and PostgreSQL ownership | [Foundation architecture](../snt-01/ARCHITECTURE.md) · [Database schema](../snt-01/DATABASE.md) · [Reference API v1](../snt-01/REFERENCE_API.md) |
| Deployment, evidence ownership, storage, and bounded runtime workloads | [System architecture](../snt-00/SYSTEM_ARCHITECTURE.md) |
| Identity, entitlement, effective reference inputs and publisher evidence | [Product requirements](../snt-00/PRODUCT_REQUIREMENTS.md) · [Data source feasibility and rights](../snt-00/DATA_SOURCE_FEASIBILITY_AND_RIGHTS.md) |
| BSS generation handling, market data, GMIE and Service 3 contracts | [Upstream and downstream contracts](../snt-00/UPSTREAM_AND_DOWNSTREAM_CONTRACTS.md) |
| Prior implementation and exact reuse scope | [Existing platform reuse matrix](../snt-00/EXISTING_PLATFORM_REUSE_MATRIX.md) · [Pinned upstream revisions](../project/UPSTREAM_REVISIONS.md) |
| Calendar, targets, attribution, missing weight and joint uncertainty | [Forecast targets and mathematics](../snt-00/FORECAST_TARGETS_AND_MATHEMATICS.md) |
| Throughput, latency, shared quotas, durability and recovery | [Performance and capacity plan](../snt-00/PERFORMANCE_AND_CAPACITY_PLAN.md) |
| Consumer presentation, provenance and historical outcomes | [Frontend explainability requirements](../product/FRONTEND_EXPLAINABILITY.md) |
| Planned sequence and release evidence | [Implementation roadmap](../snt-00/IMPLEMENTATION_ROADMAP.md) · [Execution tracker](../project/PHASE_EXECUTION_TRACKER.md) |

Sentinel owns configuration, publication, and decision state for lane C. An exchange-calendar edition, effective reference cut, source evidence and rights envelope bind each decision. Service 3 consumes lane C beside lane A from S1/S2 and lane B from GMIE. Physical infrastructure can be shared under independent storage roles and deployment identities.

Repair traversal, witness ordering and fail-closed current cuts are recorded in [the V9 correction lifecycle](../snt-04r-05r-c/DURABLE_CORRECTION_AND_INVALIDATION.md).
