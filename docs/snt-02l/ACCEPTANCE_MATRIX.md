# SNT-02L acceptance matrix

**BLOCKED — AUTHORIZATION OR INFRASTRUCTURE PREREQUISITES UNSATISFIED**

Actual market-data connectivity is **deferred** to a qualified continuous-session window. Within the allowed status vocabulary the affected gates are **BLOCKED** or **NOT TESTED**.

| Requirement | Status | Evidence |
| --- | --- | --- |
| Published baseline verification | PASS | Equal local and published SNT-02R SHA. All eight published SNT-02R blobs matched. |
| Actual authoritative all-50 roster | BLOCKED | Entitled effective edition and independently reconciled listing scope missing. |
| Current instrument-token mapping | BLOCKED | Dated pilot Kite and NSE masters missing. The retained Kite master is from 16 December. |
| Exchange calendar and market-session state | PARTIAL | Closed at the preflight time. Public schedule supports 21 December candidate. Calendar edition and date-specific qualification pending. |
| Approved data rights | BLOCKED | Written Sentinel-specific grant missing. |
| Signed deployment authorization | BLOCKED | Protected deployment binding and signed 10:00–10:15 IST approval missing. |
| Actual BSS availability | PASS | Live BSS readiness and scoped status over retained verified HTTPS. Future TLS validity remains a prerequisite. |
| Existing session-generation reuse | NOT TESTED | Generation 1 usable at preflight but expires before pilot. Sentinel fetched no credentials. |
| Independent socket allocation | BLOCKED | Sentinel allocation 0 and BSS ceiling 1, with 1 provisioned to S1. No claim issued. |
| Actual Kite WebSocket connectivity | BLOCKED | Deferred by closed-market guard and unresolved pilot prerequisites. |
| All-50 subscription dispatch | NOT TESTED | Zero broker subscription requests. |
| Actual instrument-level delivery | NOT TESTED | Zero acquired observations and no coverage denominator. |
| Actual FULL packet decoding | NOT TESTED | Zero actual cash FULL packets admitted. |
| Observation normalization | NOT TESTED | No live qualification population. |
| Deduplication | NOT TESTED | No live qualification population. |
| Durable SQL persistence | NOT TESTED | Approved Sentinel SQL ownership/storage absent. Prior fixture evidence remains applicable to its population. |
| Committed Kafka publication | NOT TESTED | Eligible Sentinel Kafka topology and topic unavailable. |
| Logical event reconciliation | NOT TESTED | No SQL/Kafka pilot population or witness cut. |
| Complete candle correctness | NOT TESTED | No evidence for complete live bars or the exact volume basis. |
| Historical connectivity | NOT APPLICABLE | Current Sentinel acquisition does not provide a historical client. Zero historical REST requested. |
| Observed latency | NOT TESTED | Zero actual timing samples. |
| Graceful shutdown | NOT TESTED | Sentinel did not start. Retained graceful fixture evidence is preserved. |
| BSS allocation release | NOT TESTED | Zero Sentinel claims and no orphan claim observed in BSS SQL. |
| Upstream service preservation | PASS | Only the retained BSS runtime and its database were started deliberately. S1 stayed stopped. Upstream repositories and existing application settings were left intact. |
| Strict zero-trading compliance | PASS | Zero order, modify, cancel or trading endpoint calls. No real, paper, demo or test trades. |
| Remaining SNT-02R performance gate | FAIL | Prior combined p99 296.8/505.1 ms exceeded 250 ms at 250/s. This is retained evidence. |
| Full-session live-market qualification | NOT TESTED | No Sentinel live sample. |
| SNT-03 readiness | PARTIAL | Separate synthetic entry available upon explicit authorization. Entitled source execution remains gated. |

[Preflight](PREFLIGHT.md) · [Reconciliation counts](OBSERVATION_RECONCILIATION.md) · [Pilot checkpoint](BSS_AND_BROKER_CONNECTIVITY.md) · [SNT-03 entry](SNT_03_HANDOFF.md)
