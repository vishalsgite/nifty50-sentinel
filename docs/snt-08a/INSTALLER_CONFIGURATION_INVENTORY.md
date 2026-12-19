# Installer inputs and boundaries

| Owner or setting | Fixture value and check |
| --- | --- |
| Sentinel Java | Java 21 and existing Maven wrapper-free build. No application property changes or new Flyway version. Preserve V1 through V23 |
| Test harness | Maven system property sentinel.research.series=true generates 14 scenarios. Environment SENTINEL_RESEARCH_FIXTURE=1 enables the local Python pipe only in the packaged test. Default off |
| Research operator | CPython 3.12.10 on PATH, standard library sqlite3, repository root, local read access to generated target panels, private write access to var. No listening ports or network clients |
| Scope | CLI --profile MARKET_ONLY, FINANCIAL or GMIE_SYNTHETIC. Only SYNTHETIC and INVENTED_RESEARCH_V1. Execution clock and expiry are fixture constants in build.py. Never provision as live rights |
| Targets | Versioned Protocol, anchor ages 5 and 15 seconds, 120 seconds settlement, neutral floor 0.0001, independent index minimum one point. Book age five seconds, prior basket age one minute. New editions require new checksums |
| Resampling | Plan specifies train, validation, calibration, evaluation, gap and rolling flag. Fixture defaults 4/2/1/2 with one-session gaps. Promotion minima are separate |
| Storage | One local SQLite writer, full synchronous commit, private ignored directories and logical content hashes. Operator must enforce disk limits, protected custody and expiry on originals and derived data. No external destinations |
| Monitoring | Reject mismatched clocks, dependencies, grants, duplicate obligations, unknown columns and checksum conflicts. Verify expected populations and remaining gates before any broader use |

The isolated Docker run needs previously installed PostgreSQL and Kafka images. It does not use incumbent Compose project names. No production startup ordering changes.
