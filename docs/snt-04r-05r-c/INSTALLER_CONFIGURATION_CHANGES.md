# Installer configuration changes

| Setting or artifact | Contract |
| --- | --- |
| Flyway V9–V11 | Adds repair generation/cursor fields on existing work, revision invalidation time and technical/financial repair indexes. Adds durable financial/history enqueue markers and supporting indexes. V10 batches market witness upserts. V11 retains authorized synthetic history eligibility. Previous migrations remain immutable. |
| `sentinel.calculations.repair-page` | Default 32, range 1–128 per invocation. No fixed limit on total identities. |
| `sentinel.technical.annualization.edition` | Optional explicit synthetic convention with the `fixture-` prefix. |
| `sentinel.technical.annualization.sessions-per-year` | Configured scale 1–366. Fixture oracle uses 249. No value is assumed for real authority. |
| `sentinel.technical.annualization.regular-session-minutes` | Configured regular continuous length, 1–1440. Fixture oracle uses 375. |
| `/api/v1/technical/ratios` | Existing technical bearer authorization. Accepts listing, source, market and knowledge cut, returns eligible revision and dependencies. |
| Data retention and dispatch | Use existing PostgreSQL, migration roles, Kafka, expiry and worker settings. The application still requires authorized synthetic grants. |

[Existing inventory](../snt-04r-05r/INSTALLER_CALCULATION_WORK.md)

See the [C.1 Installer configuration](../snt-04r-05r-c.1/INSTALLER_AND_ROADMAP.md) for additive V12 and V13 settings and dependencies.
