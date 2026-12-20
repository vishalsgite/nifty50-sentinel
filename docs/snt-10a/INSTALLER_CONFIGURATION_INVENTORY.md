# Installer configuration

| Setting | Contract |
| --- | --- |
| SENTINEL_FORECAST_ENABLED | Defaults to false. True requires the loopback bind and disabled live provider, BSS, acquisition, messaging and GMIE |
| SENTINEL_FORECAST_BEARER | Private installation credential of at least 32 characters. Inject through owner-local secret configuration |
| SENTINEL_FORECAST_PYTHON | Absolute path to the pinned Python interpreter |
| SENTINEL_FORECAST_CODE | Reviewed Sentinel source checkout used by the worker |
| SENTINEL_FORECAST_ARTIFACTS | Owner-local catalog and protected data files directory |
| SENTINEL_FORECAST_CATALOG_SHA256 | Out-of-band SHA-256 pin for catalog.json |
| SENTINEL_FORECAST_HORIZONS | Optional allowlist. Default M1, M3, M5, M10, M15, M25, M30, M60 and REMAINING_SESSION |
| SENTINEL_FORECAST_WORKERS | Default one, range one to four. Each loads its own immutable models |
| SENTINEL_FORECAST_QUEUE | Default 18, range one to 200 outstanding horizon jobs |
| SENTINEL_FORECAST_ATTEMPTS | Default three, range one to eight |
| SENTINEL_FORECAST_TIMEOUT_MS | Default 5000, range 250 to 30000 for worker response |
| SENTINEL_FORECAST_LEASE_MS | Default 15000. Minimum twice worker timeout plus 500 ms, maximum 120000 |
| SENTINEL_FORECAST_POLL_MS | Default 100, range 25 to 2000 |
| Existing DB settings | Sentinel-owned PostgreSQL and Flyway schema, with additive V24 |
| Actuator metrics | Existing protected actuator route. Use the reference read credential for metrics |

Use Java 21 and the existing pinned Python 3.12 and NumPy 2.2.6 environment. Pin the packaged jar and deployment source. Install source and private artifact files under owner-controlled access and keep them outside Git. Use a separately approved security and retention policy for any future operational state. The platform installer owns the SQL curator identity and local credential rotation.
