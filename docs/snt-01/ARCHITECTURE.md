# Reference foundation architecture

```mermaid
flowchart LR
  F["Owner-approved local artifact"] --> I["Import CLI<br/>checksum, strict schema, policy"]
  I --> V["Reference validation<br/>coverage, identity, actions, weights"]
  V --> A["Audit and admission<br/>single writer per index and scope"]
  A --> P[("Sentinel PostgreSQL<br/>audit, immutable editions and indexes")]
  A --> W["Post-commit visibility witness"]
  W --> P
  P --> Q["Point-in-time query service"]
  Q --> H["Read-only reference API v1"]
  H --> C["Authorized Sentinel consumers"]
```

| Module | Responsibility |
| --- | --- |
| `SentinelApplication` and `config` | Independent Java 21 application, validated configuration, Clock, Hikari, Flyway and Actuator. Only the import profile runs a CLI and exits. |
| `reference` | Typed reference facts, validation, source rights, exact decimal arithmetic, effective and knowledge cuts, query statuses and provenance. |
| `reference.importing` | Bounded local file reads, digest checking, validation, audit and retry policy. The same executable starts the import process when the profile is explicit. |
| `reference.store` | Sentinel-owned JDBC projections, transaction boundaries, audit and indexed lookup by immutable edition/slice. |
| `reference.api` | Versioned Spring MVC queries, a separate read bearer, small error codes and `Cache-Control: no-store`. Actuator supplies liveness, database readiness and gated metrics. |

The transaction that accepts an edition's data writes all member, lookup and action rows together. A second transaction records the post-commit witness and accepted outcome. Readers only select witnessed editions. Exact-byte replay recovers a durable unwitnessed edition. Concurrent reads pin one immutable edition per response, and concurrent imports take a row lock per index and scope. Cross-route consumers retain the same cut and check `editionId` before joining responses.

Authority and fixture use different policy scopes, natural keys and editions. The default runtime authorizes neither a production artifact source nor authoritative reads. Local and isolated integration profiles configure the fixture source. The app exposes health as operational readiness. Dataset eligibility is carried by reference results, including an empty installation.

PostgreSQL is the only SNT-01 runtime dependency beyond the JVM. The service validates the database identity before migrations and binds the schema to a configured installation. TimescaleDB compatibility uses ordinary PostgreSQL tables. Kafka's future boundary consists of a validated Sentinel-only topic prefix and consumer group. No Kafka client, BSS client, broker acquisition, shared database write or provider connection is present. BSS remains the only Kite session owner.

Reference IDs and provenance let Zerored V2 retain the issuer for financials, security and listing for technical calculations, and taxonomy for company/sector news and contribution joins. Future company and sector attributions should carry the same reference cut and weight basis as the basket. Service 3 retains its own lane C ingestion. The API contains reference facts and raw financial reference units. Forecasts, features, news, uncertainty and historical outcomes belong to later phases. [Frontend evidence requirements](../product/FRONTEND_EXPLAINABILITY.md) [Downstream design](../snt-00/UPSTREAM_AND_DOWNSTREAM_CONTRACTS.md).

The chosen stack is Java 21, Maven, Spring Boot 4.1.3 and PostgreSQL 16. Docker packages the Boot jar on a digest-pinned Java 21 runtime with a numeric unprivileged UID. The same database ownership boundary applies whether the physical host is shared or dedicated. [Spring Boot version requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html) [Spring Boot 4.1.3 release](https://spring.io/blog/2026/11/20/spring-boot-4-1-3-available-now/).
