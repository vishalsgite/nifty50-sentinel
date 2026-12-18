# Guarded acquisition and deployment contract

## Startup path and authority

The packaged application starts in reference-only mode. Four false defaults remain in `application.yml`. A coordinated acquisition attempt sets the four flags together and requires a time-bound, signed owner approval. Reference imports run in a separate process with all four flags false. The synthetic test launcher lives in test sources and is absent from the executable archive.

The earlier SNT-02 Guardian Review rejected replacing the unconditional startup guard and the accepted Git revision preserved it. For SNT-02R the owner explicitly authorized guarded startup code and isolated fixture testing. The guarded edit was approved through the normal review mechanism. The actual pilot and its signed deployment authorization remain separate. No approval file with a real deployment binding was created in this phase.

```mermaid
flowchart TD
    boot[Start sealed Sentinel package] --> intent{All four acquisition switches agree}
    intent -->|All off| reference[Reference API and owned database health]
    intent -->|Mismatch| reject[Fail startup]
    intent -->|All on| approval[Verify pinned owner key, signature, exact scope and time]
    approval --> authority[Resolve qualified authoritative roster, rights and calendar]
    authority --> storage[Validate Sentinel SQL and Kafka configuration]
    storage --> bss[Verify TLS BSS metadata, usable credentials and positive budget]
    bss --> lease[Acquire exact Sentinel SQL owner and initialize fenced publisher]
    lease --> outbox[Replay eligible pending obligations before opening if at bound]
    outbox --> claim[Obtain exact positive BSS process allocation]
    claim --> stream[Open one Kite WSS and dispatch all 50 FULL]
    stream --> healthy[Readiness needs 50 fresh durable receipts and available publication]
    healthy --> retire[Stop admission, drain, close, confirm claim and release exact owner]
```

The production bean requires live scope `AUTHORITATIVE`, one qualified all-50 edition and a useful knowledge cut. It refuses a fixture or a changed roster digest and requires the whole signed window to fit the qualified current continuous session and the authority freshness/expiry bounds. Acquisition and actual receipt deadlines also honor the BSS generation, usable session and licensed right. Withholding previous data outside the valid right leaves the durable obligation visible for operator resolution. No hot-path reference database lookup or remote service request occurs per packet. [Bootstrap](../../src/main/java/com/zerored/sentinel/market/ApprovedMarketBootstrap.java) · [Runtime](../../src/main/java/com/zerored/sentinel/market/MarketRuntime.java)

## Approval artifact

Provision `sentinel.acquisition.approval.document`, `signature`, `owner-public-key` and `owner-public-key-sha256` via protected configuration and read-only mounts. The owner signs exact UTF-8 JSON bytes with Ed25519. Supply the raw 64-byte signature encoded with standard RFC 4648 Base64 without whitespace and the X.509 SubjectPublicKeyInfo DER public key. Pin the lowercase SHA-256 of the exact DER in an independently controlled deployment configuration. The private key stays with the owner. Neither a user interface toggle nor the import-authority digest is a pilot authorization.

Use version 1 and camelCase JSON keys matching the code. Numeric and time values below only illustrate the shape. It is an unsigned template that cannot activate anything.

```json
{
  "schemaVersion": 1,
  "approvalId": "<owner-decision-id>",
  "startsAt": "<approved-UTC-start>",
  "expiresAt": "<exclusive-approved-UTC-end>",
  "maximumPendingObservations": 10000,
  "binding": {
    "installation": "<Sentinel-installation-id>",
    "indexId": "NIFTY_50",
    "referenceSource": "<authorized-source-id>",
    "referenceSha256": "<qualified-artifact-SHA256>",
    "calendarSha256": "<approved-calendar-SHA256>",
    "rightsId": "<written-right-id>",
    "rightsExpiresAt": "<licensed-UTC-expiry>",
    "retention": "PT1H",
    "allowUnclassifiedCollection": false,
    "database": "<Sentinel-database>",
    "schema": "<Sentinel-schema>",
    "databaseRole": "<Sentinel-runtime-role>",
    "databaseUrlSha256": "<SHA256-of-exact-UTF8-JDBC-url>",
    "topic": "<Sentinel-observation-topic>",
    "kafkaBootstrapServers": "<TLS-bootstrap-list>",
    "bssUrl": "<approved-BSS-HTTPS-URI>",
    "consumerId": "sentinel",
    "brokerOwner": "<confirmed-owner-id>",
    "brokerAccount": "<confirmed-account-id>",
    "brokerApplication": "<confirmed-application-id>",
    "brokerPublicKeySha256": "<SHA256-of-exact-UTF8-expected-API-key>",
    "maximumSockets": 1
  }
}
```

`startsAt` is inclusive and `expiresAt` exclusive. Use UTC offsets or `Z` with precision no finer than microseconds and include no credentials in the JSON or JDBC URL. Maximum pending is a signed stop threshold checked with a bounded SQL probe at the control cadence; in-flight batches can take the count beyond the threshold. Store the approval ID and input digests with the owner's decision, not the signature or secret values in published evidence. Keep protected HTTPS credentials, trust and storage ACLs under separate deployment control. Change the relevant approval whenever a bound value changes. [Approval verifier](../../src/main/java/com/zerored/sentinel/market/ActivationApproval.java)

## Installer inventory

| Concern | Required startup configuration and validation |
| --- | --- |
| Identity and switches | Set `SENTINEL_INSTALLATION_ID` and keep `SENTINEL_PROVIDER_LIVE_ENABLED`, `SENTINEL_BSS_ENABLED`, `SENTINEL_MESSAGING_ENABLED` and `SENTINEL_ACQUISITION_ENABLED` false for defaults, import jobs and ordinary rollouts. Route only the private API/health port. An enabling deployment is a distinct owner action. |
| Baseline migrations | Provision the dedicated Sentinel database, schema and owner. Apply unchanged Flyway V1–V4 as the migration role. If using TimescaleDB, preinstall the approved extension before V3. V3 then uses the time-series variant. V4 stores append-only candle revisions. Use configured `spring.flyway.url/user/password` or an isolated authorized migration job, followed by runtime `spring.flyway.enabled=false` if the schema is already fully migrated. The runtime startup probe checks V1–V4 success, schema usage and the logged journal objects. [SNT-01 schema](../snt-01/DATABASE.md) · [SNT-02 contracts](../snt-02/MARKET_CONTRACTS.md) |
| Database identity and grants | `SENTINEL_DB_URL`, `SENTINEL_DB_NAME`, `SENTINEL_DB_SCHEMA`, `SENTINEL_DB_USER`, `SENTINEL_DB_PASSWORD` and Hikari timeouts. Runtime needs CONNECT and schema USAGE, SELECT on Sentinel installation, reference catalog and Flyway history, INSERT into `market_owner`, `market_tail`, `market_outbox`, `market_receipt`, `market_observation` and `market_gap`, and UPDATE on owner, tail and outbox. Provide SELECT on those six tables and USAGE on the outbox and gap sequences (record grants for TimescaleDB chunks through the ownership policy). Use a sanctioned restricted role for separate reference import, candle revision writes, purge and operator fencing. At startup the existing idempotent installation binder attempts INSERT and then SELECT on `sentinel_installation`. Pre-seed the approved identity and grant just those operations on that table. No application role receives upstream access. |
| SQL readiness and retention | Use dedicated PostgreSQL WAL/data persistence on approved durable volumes, synchronized clocks and a writable primary. Code checks role/database, `synchronous_commit=on`, `fsync=on`, `full_page_writes=on`, logged tables and requisite grants. Approve environment-specific log/volume encryption, TLS to remote PostgreSQL, failure-domain replication, WAL archive and restored backup retention/purge. Configure role-level SQL timeouts and the container grace period. Establish the production purge mechanism by rights-bound rows, outbox state, backups and evidence dependencies before activation. |
| Kafka | `sentinel.messaging.topic-prefix` and `consumer-group` plus `sentinel.acquisition.kafka.bootstrap-servers`, `security-protocol`, and optional protected `client-secrets-file` with TLS credentials/trust and approved SASL properties. Only `SSL`/`SASL_SSL` and strict host identity. Precreate `<topic-prefix>.observation.v1` with approved partitions, RF at least 3, min ISR at least 2, `cleanup.policy=delete` and a positive `retention.ms` bounded to the grant. Require current ISR at or above the topic's configured minimum on every partition. Require topic description/config access and exact topic write for the producer, plus coordinator access for `sentinel-<installation>-market-authoritative`. Use an independently authorized `read_committed` group for reconciliation. Topic settings and access remain separate from storage deadlines of Kafka segments, logs and backups. |
| Authority and clock | `sentinel.reference.*`, `sentinel.access.authoritative-reads` and `SENTINEL_REFERENCE_READ_BEARER` for protected APIs. Configure approved site-specific maximum ages and exact source editions. Mount `sentinel.acquisition.calendar.file` and pin `sha256`. Bind rights ID, source, expiry, normalized keep/publish, retention and whether unclassified observations are entitled using `sentinel.acquisition.rights.*`. Raw payload handling stays transient. |
| BSS and transport | `sentinel.bss.base-url`/`consumer-id` and protected `sentinel.acquisition.broker.*`. Supply only the scoped consumer bearer and anticipated account binding. Use the approved TLS trust and default fixed `wss://ws.kite.trade/`. Allow only owner-approved BSS and market WSS egress. Positive BSS process allocation follows local ownership. [Shared BSS plan](REFERENCE_AND_BSS_PREFLIGHT.md#bss-contract-and-coexistence) |
| Bounded operation | `sentinel.acquisition.startup-timeout`, `broker.*` deadlines and freshness, `buffers.*` (including 64 MiB wire-buffer bound), `kafka.*` batch/poll/delivery timeout, and signed pending threshold. Spring/Maven, JVM/container CPU, heap and memory limits, disk quota, graceful signal order and distinct audit storage are supplied by the deployment. [Baseline property units/defaults](../snt-02/OPERATIONS.md#startup-and-safety) |

Server TLS termination and ingress policy belong to the approved deployment. Mount secrets read-only or use the approved Spring config tree, and keep application, Kafka, BSS, health and reference read principals separate. The repository has a non-root Java 21 [Dockerfile](../../Dockerfile) and broker-free [development Compose](../../compose.yml). The [Installer requirements](../../deploy/snt02r-market-readiness.yml) describe the deployment envelope without starting infrastructure or issuing grants.

## Health, cuts and recovery

- `/actuator/health/liveness` is process liveness. `/actuator/health/readiness` includes the owned database and `marketAcquisition`. With flags disabled it reports normal reference readiness. With acquisition enabled, it withholds readiness until 50 authorized, dispatched, first-observed and fresh durable observations are covered on the current stream and publication is healthy. Probe response detail remains hidden. The private bearer-protected `GET /api/v1/market/status` gives acquisition state, reason, pending count and gateway coverage/charge details. `/actuator/metrics` uses the same private authorization policy. [Health indicator](../../src/main/java/com/zerored/sentinel/market/MarketActivationHealth.java) · [Status contract](../../src/main/java/com/zerored/sentinel/market/MarketStatusController.java)
- Startup-only inputs include flags, signed approval, trusted key, database and Kafka endpoints/identity, retention, completed calendar edition and process/resource limits. BSS status/generation, credential usability, receipt freshness and observation coverage refresh on the supervisor. Reference effective cuts are reevaluated while the approved digest and scope remain effective. A new source digest or effective calendar can require stopping and separate approval, with no automatic live authority promotion.
- On retirement stop receipt, drain accepted in-memory work while still authorized, then drain the outbox within the remaining rights and configured deadline. Confirm socket termination, exact BSS process release and finally SQL lease release. After cancellation, dependency failure or claim ambiguity, keep the corresponding charge/owner visible for documented recovery. A confirmed database commit survives a process crash; input still in memory can be lost and must remain an explicit gap.
- On restart the runtime verifies its own SQL role and durable journal, then obtains the exact scope lease. If previously admitted obligations have reached the launch threshold, recover eligible obligations under that lease before opening a fresh socket. If the head cannot be replayed under current rights or recovery times out, surface the failure and retain pending IDs. On an unclean predecessor, establish the actual transport/process fate and BSS allocation release first, then use the fenced SQL recovery procedure. Kafka acknowledgements that weren't recorded in SQL can produce stable logical IDs again. [Durability details](VERIFICATION.md#durability-and-reconciliation)
