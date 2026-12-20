# Installer inventory and SNT-11B entry checklist

| Setting | Isolated scope |
| --- | --- |
| SENTINEL_OPERATIONAL_QUALIFICATION_ENABLED | Defaults to false. Requires the integration profile, basket and technical fixture settings, owned loopback storage and disabled provider, BSS, ordinary messaging, acquisition and forecast output |
| SENTINEL_OPERATIONAL_QUALIFICATION_APPROVAL | Nonzero fixture approval UUID persisted with each source. Deployment must record the issuer and authorization separately |
| SENTINEL_OPERATIONAL_QUALIFICATION_EXPIRES_AT | Required UTC expiry less than eight hours at activation |
| SENTINEL_OPERATIONAL_QUALIFICATION_PRICE_HISTORY_ENABLED | Defaults to false. Optional authenticated inspection of exact cash and independent index quote grids. Requires the existing isolated operational qualification and basket profile |
| SENTINEL_OPERATIONAL_QUALIFICATION_PRICE_HISTORY_MAX_AGE_MINUTES | Defaults to 15. Accepts 1?60 minutes. One read transaction at a time with a 10-second database deadline. Use the existing approved calendar, reference, benchmark and access settings |
| SENTINEL_OPERATIONAL_QUALIFICATION_HORIZONS | Optional exact horizon list. Defaults to the nine existing names |
| SENTINEL_FORECAST_OUTBOUND_PUBLISH | Defaults to true only when the existing outbound fixture is enabled. Set false to pause transport while maintaining atomic obligations |
| Private access | Existing separate owner/reader settings and authenticated result and retry routes. Never expose synthetic custody on public endpoints |
| Storage and rollback | Additive V26 and V27 on owned PostgreSQL. Preserve original identities and grants. Stop or pause transport without clearing outbox rows |
| Packaging and memory | Java 21 boot jar, pinned Python 3.12/NumPy runtime, protected source checkouts and immutable artifact pins. Retain separate installer-managed migration and runtime roles for production |
| Broker and recipient | Existing restricted namespace and protected recipient key. Local tests used encrypted payloads on a loopback plaintext Kafka listener. Enterprise TLS, ACLs, recipient key rotation and separate production roles remain unqualified |
| Health | Private fixture readiness and scheduler assembly/error metrics. Observe closed sources, withholding, receipt clocks, backlog and durable retry counts independently of process liveness |

## Entry evidence required before any live run

| Gate | Required independently verified evidence |
| --- | --- |
| Cohort and cash mappings | Current authority documents, effective constituent slice, exact cash exchange/series/token identity, dated changes and exceptional cohort disposition |
| Calendar and action basis | Exchange calendar, special sessions, auction boundaries, split and corporate-action basis, effective weights/shares/IWF and exact divisor source |
| Rights by purpose | Written retention, display/non-display, analytics, history, training, downstream release and recipient permissions for broker, index, filings and GMIE separately |
| Access and shared capacity | BSS's sole manual session process, explicit positive Sentinel allocation, physical shared socket and REST budget including S1 and recovery |
| Transport and retention | Pilot-valid TLS and host scopes, broker ACLs, independent production storage, capacity and failure-domain evidence, least-privilege deployment and verified UTC offset |
| Forecast authorization | Complete prospective causal model-input path, frozen eligible registration, original predictive and timing gates, explicit owner-approved live window with permitted endpoints |

Do not enter the live window until the owner approves the exact deployment and evidence. Stop ingest immediately on expired approval, BSS invalidation or unexpected authentication, missing positive allocation, roster or reference mismatch, loss of clock bounds, unqualified policy scope, sustained journal backpressure, duplicate ownership or any attempted order path. Preserve durable receipts and report the cause. The pilot has zero trading authority. SNT-11B entry remains a separate decision.
