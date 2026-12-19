# Installer inventory for asynchronous calculation work

V8 adds `calculation_dispatch_grant` and `calculation_work` to the Sentinel schema. Trigger functions use the schema search path captured during the migration. Source updates and enqueue share a SQL transaction. Worker jobs are leased by token, populated with a generation, and acknowledge only their claimed generation. A newer update can coalesce waiting work without deleting a claimed obligation.

| Configuration | Default | Meaning |
| --- | --- | --- |
| `sentinel.calculations.technical` | false | Requires the enabled synthetic technical fixture, calendar pin and explicit fixture expiry. |
| `sentinel.calculations.financial` | false | Requires the enabled synthetic financial fixture, allowed source and exact reporting context. |
| `sentinel.calculations.workers` | 2 | Scheduled workers, validated 1–4. |
| `sentinel.calculations.batch` | 16 | Jobs per poll, validated 1–100. |
| `sentinel.calculations.attempts` | 6 | Bounded claim attempts, validated 1–20. |
| `sentinel.calculations.poll` | 250ms | Validated 50ms–10s. |
| `sentinel.calculations.retry` | 1s | Validated base delay 100ms–30s with a capped multiplier. |
| `sentinel.calculations.lease` | 45s | Claim lease, validated 20s–5m. |
| `sentinel.calculations.history-days` | 20 | Depth in calendar days for default historical intraday initialization, validated 0–366. |
| `sentinel.calculations.daily-history-days` | 120 | Daily history initialization span in calendar days, validated 1–366. Presence of sufficient qualified sessions determines warmup. |
| `sentinel.technical.daily-volatility` | 5, 10, 20, 30, 60 | Up to 16 unique daily sample lookbacks between 2 and 512. Configured values outside the available coverage remain withheld. |
| `sentinel.calculations.maximum-snapshots` | 20000 | Per-bucket reconstruction limit, validated 1–200000. |
| `sentinel.calculations.valuation-cadence` | 5s | Whole seconds, validated 1–300. |

Use the existing owned durable PostgreSQL configuration, existing Kafka acquisition configuration and existing Micrometer infrastructure. Grant writers need the existing schema privileges plus register/work read and write rights. Preserve work rows and lease evidence during recovery. The grant expires with the synthetic fixture authority and work cannot outlive input retention. Grants allow sources to queue work during a worker restart. Configure bearer tokens through the existing secret mechanism. The default profile leaves real acquisition and financial providers disabled.

[Migration source](../../src/main/resources/db/migration/V8__fixture_calculation_work.sql) · [Technical settings](../snt-04/DATABASE_AND_INSTALLER_INVENTORY.md) · [Financial settings](../snt-05/DATABASE_AND_INSTALLER_INVENTORY.md)

The addendum uses the existing observation/security clock index and existing technical ledger. A book block attaches to a technical one-minute result. The result inherits the earliest applicable source expiry, and V1–V8 remain intact. [Formula catalogue](MATHEMATICAL_FORMULA_CATALOGUE.md)

V9–V11 repair, source-marker, batch dispatch and optional synthetic annualization settings are described in the [current Installer inventory](../snt-04r-05r-c/INSTALLER_CONFIGURATION_CHANGES.md).

The [C.1 Installer inventory](../snt-04r-05r-c.1/INSTALLER_AND_ROADMAP.md) specifies grant restoration, reconciliation markers and expectation evidence for the successor stack.

The [C.2 installer contract](../snt-04r-05r-c.2/INSTALLER_CONFIGURATION_CONTRACT.md) and [machine-readable inventory](../snt-04r-05r-c.2/installer.json) describe V14 and supersede the worker layout and bounds documented for the V8 release.
