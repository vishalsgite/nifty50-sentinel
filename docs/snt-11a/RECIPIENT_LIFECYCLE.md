# Recipient lifecycle and recovery

V26 binds route admission at submission. Existing V25 jobs with a retained initial event carry proven intent. Legacy pending jobs without that evidence retain local-only scope. Drain any authorized V25 backlog before rollout when historical intent cannot be independently recovered.

| Mode | New jobs | Existing authorized jobs |
| --- | --- | --- |
| Outbound disabled | Local-only, with no recipient obligation | A prepared recipient job waits for the original route instead of publishing without its obligation |
| Outbound configured, publishing paused | Explicit recipient admission. Visibility and initial outbox commitment remain atomic | Pending delivery and prior exact event identity remain durable |
| Original publisher resumed | Admit while the configured grant is valid | Reconcile leases, outbox and acknowledgement under the same recipient and key identity |
| Different recipient, key or scope at restart | Refuse silent replacement | Preserve old event identity, closures and local readback rules |

An exhausted initial delivery remains visible in the operational ledger as failed. An outcome with no confirmed initial publication receives an explicit SUPPRESSED disposition. The outcome still belongs to its own local immutable history. Revocation, expiry and supersession retain the need for a body-free invalidation even when the original body did not arrive. A successor receives a distinct identity and predecessor link. Recipient readback requires an initial forecast and complete predecessor chain for outcome visibility. A missing initial or delayed lower revision cannot produce a training feature.

The authorized operator can call POST /api/private/v1/forecasts/lane/retry/{event} for a failed, still-entitled event. The action preserves the original event identity, records prior attempts and reason, and applies a new bounded attempt budget. Expired or revoked forecasts refuse replay. Reconciliation is at-least-once with stable logical deduplication. Prior terminal suppressions remain auditable.

The Feature Engineering checkpoint retains the previous exact mapping document. Feature Engineering itself owns the topic allowlist, adapter, commit ordering, joins and independent A+B versus A+B+C evaluation on identical eligible populations. Sentinel has a reference consumer with independent custody only.
