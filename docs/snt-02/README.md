# SNT-02 acquisition foundation

| Concern | Document |
| --- | --- |
| Owned receive, supervision, storage and publication | [Architecture](ARCHITECTURE.md) |
| BSS v1 integration and upstream reference evidence | [BSS contract and platform reuse](BSS_AND_REUSE.md) |
| Market observations, wire schema, ordering and bars | [Contracts](MARKET_CONTRACTS.md) · [Event JSON Schema](market-event-v1.schema.json) |
| Provisioning, typed configuration and runbook | [Configuration and operations](OPERATIONS.md) |
| Actual tests, workloads, fault recovery and dispositions | [Qualification](QUALIFICATION.md) · [Acceptance matrix](ACCEPTANCE_MATRIX.md) |
| Separate live authorization and subsequent-phase entry | [Handoff](HANDOFF.md) |
| Persistent task and verification checkpoints | [Execution ledger](EXECUTION.md) |

The starting SNT-01 revision is `cd3e45ae259b2ae9ae6f18e1eb138b8d37886231`. The deployed application retains its live acquisition guard. SNT-02 qualifies the acquisition components through controlled synthetic fixtures. The owner-approved live startup composition and exact pilot checks remain separately gated.
