# SNT-03 historical market-data corpus

SNT-03 adds Sentinel-owned historical jobs, versioned OHLCV, coverage, and point-in-time corporate-action views. It executes against a bounded local HTTP fixture with an independent PostgreSQL TimescaleDB database. Historical runtime and routes default to disabled. Actual data acquisition, broker authentication, unrestricted retention, trading and upstream service integration are outside the authorization for this phase.

| Topic | Document |
| --- | --- |
| Ownership, integration and storage | [Architecture and storage](ARCHITECTURE_AND_STORAGE.md) |
| Broker contract, rates, scope and rights | [Provider capabilities](PROVIDER_CAPABILITIES.md) |
| Operator, HTTP and downstream contracts | [Acquisition and query contract](ACQUISITION_AND_QUERY.md) |
| Bitemporal identity, calendar and revision clocks | [Identity and availability](IDENTITY_AND_AVAILABILITY.md) |
| Prices, adjustment, return and source authority | [Corporate actions](CORPORATE_ACTIONS.md) · [Live comparison](LIVE_RECONCILIATION.md) |
| Startup, scheduling, recovery and retention | [Operations and configuration](OPERATIONS.md) |
| Executed checks and acceptance | [Verification](VERIFICATION.md) · [Performance](PERFORMANCE.md) · [Acceptance matrix](ACCEPTANCE_MATRIX.md) |
| Handoff and continuity | [SNT-04 entry](SNT_04_HANDOFF.md) · [Execution checkpoint](EXECUTION.md) |

The SNT-02L pilot, full-session live qualification and SNT-02R combined p99 threshold remain independent. [SNT-02L acceptance](../snt-02l/ACCEPTANCE_MATRIX.md) · [SNT-02R benchmark](../snt-02r/VERIFICATION.md#capacity)
