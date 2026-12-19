# NIFTY 50 Sentinel

This service is part of **Veryathis**. Develop from `C:\Users\vshls\Veryathis\nifty50-sentinel` and publish through `origin` to [the primary GitHub repository](https://github.com/vishalsgite/nifty50-sentinel). Keep owner-local configuration and evidence out of Git.

NIFTY 50 Sentinel owns constituent reference, market intelligence and future forecasting for the effective NSE cash-equity constituents of the NIFTY 50. SNT-01 delivers a standalone reference service with effective and knowledge cuts, audited local imports and read-only versioned queries. SNT-02 adds a verified broker-free cash-equity acquisition foundation with BSS protocol handling, durable journaling, Kafka and candle revision components. SNT-02R adds default-disabled, owner-bound startup and verifies packaged activation, replay and shutdown using isolated fixtures. Pilot preflight, the real source/rights gates and separate owner approval remain open. [SNT-02R readiness](docs/snt-02r/README.md) [SNT-02 engineering evidence](docs/snt-02/README.md) [SNT-01 documentation](docs/snt-01/README.md) [Phase tracker](docs/project/PHASE_EXECUTION_TRACKER.md) [Known limitations](docs/project/KNOWN_LIMITATIONS.md).

This repository owns its deployment, database, configuration and reference state. BSS owns Kite sessions and socket allocation. S1/S2 remain the market and derivatives lane, GMIE owns external news and context, and Service 3 owns downstream predictions and storage. Sentinel will supply lane C after its forecasts and consumer contract are qualified. [Architecture index](docs/architecture/README.md) [Pinned upstream revisions](docs/project/UPSTREAM_REVISIONS.md).

## Build and verify

Use Java 21, Maven 3.9 and Docker with Linux containers for the isolated integration and packaging checks. Run from the repository root.

```powershell
mvn -B -ntp clean verify
.\scripts\verify-snt-01.ps1 -Container
.\scripts\verify-snt-01.ps1 -Timescale
```

The verification script expects the pinned PostgreSQL, TimescaleDB and Java runtime images in the local Docker cache. It creates an isolated test database with a random loopback port and removes only resources it created. `-Offline` uses the local Maven cache. If scripts are restricted by the host execution policy, run the [documented Maven and Docker equivalents](docs/snt-01/TEST_EVIDENCE.md#reproduce) from an approved terminal. The PostgreSQL integration Maven profile expects `SENTINEL_IT_DB_URL`, `SENTINEL_IT_DB_USER` and `SENTINEL_IT_DB_PASSWORD` from a disposable database. The build's default profile executes the unit suite.

## Run locally with the synthetic fixture

Set `SENTINEL_DB_NAME`, `SENTINEL_DB_URL`, `SENTINEL_DB_USER`, `SENTINEL_DB_PASSWORD` and `SENTINEL_REFERENCE_READ_BEARER` in your process or use an external Spring config. The included `.env.example` documents the Compose substitution names. Use an independent database and a generated bearer. For the default Compose port, the URL is `jdbc:postgresql://127.0.0.1:55432/sentinel`. [Configuration](docs/snt-01/CONFIGURATION.md).

```powershell
docker compose up -d sentinel-reference-db
mvn -B -ntp package
$env:SENTINEL_IMPORT_ROOT = (Resolve-Path fixtures/reference).Path
$env:SENTINEL_IMPORT_FILE = 'synthetic-50-v1.json'
$env:SENTINEL_IMPORT_SHA256 = '26f0bd0c9ddd9d6f00ae0f0c0eb9ab24133f51ae2220bb47260138963c8866cf'
java -jar target/nifty50-sentinel-0.1.0-SNAPSHOT.jar --spring.profiles.active=local,import
java -jar target/nifty50-sentinel-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

The import emits one JSON result and exits. From a second terminal with the same read bearer, query the reference service. The separate weights route supplies weight quality, observed coverage and its basis.

```powershell
$headers = @{ Authorization = "Bearer $env:SENTINEL_REFERENCE_READ_BEARER" }
Invoke-RestMethod 'http://127.0.0.1:8080/api/v1/reference/universe?scope=SYNTHETIC' -Headers $headers
```

The output labels the fixture `SYNTHETIC_FIXTURE`. Liveness and readiness are exposed under `/actuator/health/liveness` and `/actuator/health/readiness`. A provisioned, enabled acquisition also requires fresh all-50 delivery and healthy publication at readiness. [Reference query contract](docs/snt-01/REFERENCE_API.md) [Import and audit guide](docs/snt-01/REFERENCE_IMPORT.md).

## Research and product requirements

The [documentation index](docs/README.md) links all twelve preserved SNT-00 documents, the [implementation roadmap](docs/snt-00/IMPLEMENTATION_ROADMAP.md) and [Zerored V2 explainability requirements](docs/product/FRONTEND_EXPLAINABILITY.md). The 2% relative basket Brier improvement remains a proposed minimum initial qualification gate against the strongest preregistered eligible baseline, with a paired confidence requirement. The objective remains sustained incremental out-of-sample value across direction, magnitude, calibration, coverage, freshness and downstream use. [Evaluation protocol](docs/snt-00/QUANTITATIVE_RESEARCH_AND_EVALUATION.md).
