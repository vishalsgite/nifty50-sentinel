# Configuration reference

Inject runtime secrets through the deployment environment or a Spring config tree. Keep `.env` untracked. Docker Compose reads its `.env` for substitution. A Java process started in PowerShell needs its own process environment variables or external Spring configuration. Mount approved input files read-only with operating-system permissions that restrict changes to their intake owner.

| Setting | Default and contract |
| --- | --- |
| `SENTINEL_DB_URL`, `SENTINEL_DB_USER`, `SENTINEL_DB_PASSWORD` | Required connection for the dedicated Sentinel database and role. Set the platform's verified JDBC TLS options when using a shared remote host. |
| `SENTINEL_DB_NAME`, `SENTINEL_DB_SCHEMA` | `sentinel`. Both must be Sentinel-prefixed safe PostgreSQL identifiers of at most 54 characters. The connected database must match the configured name before Flyway runs. |
| `SENTINEL_INSTALLATION_ID` | `sentinel`. Lowercase account-safe deployment identifier stored by the installation. Use a distinct instance identity and independent database/schema per deployment environment. |
| `SENTINEL_DB_POOL_SIZE`, `SENTINEL_DB_POOL_TIMEOUT_MS` | 8 pooled connections and 3,000 ms connection wait. Bound total database connections across both services outside the application. |
| `SENTINEL_BIND_ADDRESS`, `SENTINEL_PORT` | `127.0.0.1:8080`. The internal container can bind wider for a verified private/TLS ingress. Keep health probes private. |
| `SENTINEL_REFERENCE_READ_BEARER` | Empty disables reference and metrics reads. Set a separately issued 32–160 character URL-safe bearer for authorized callers. Rotate by redeployment. |
| `SENTINEL_AUTHORITATIVE_READS` | `false`. Setting it true requires the read bearer and a configured authoritative source. Each edition is also checked against its artifact SHA, authority, rights and expiry before disclosure. |
| `sentinel.reference.index-id`, `expected-members` | `NIFTY_50`, 50. Expected count can be 1–250. Lock the declared production scope to the authorized cash-equity product. |
| `sentinel.reference.exchange`, `segment`, `series`, `required-provider`, `market-zone` | `NSE`, `CASH`, `EQ`, `KITE`, `Asia/Kolkata`. Primary slots are scoped to this venue and series. Provider token is a mapping under a listing. |
| `sentinel.reference.maximum-reference-age`, `maximum-weight-age` | 180 days from edition publication and seven days from the weight observation, evaluated at the decision cut. Positive durations up to 3,650 days. These are initial fixture policies. An entitled release may tighten them. |
| `sentinel.reference.exact-weight-tolerance`, `minimum-rounded-precision` | `0.00000001` fraction, four decimal places. Exact tolerance is in [0, 0.0001] with at most 18 places. Rounded precision is in [1,18]. The arithmetic and bounds are documented in the [conventions](NUMERICAL_TEMPORAL_CONVENTIONS.md). |
| `sentinel.reference.sources.<source-id>` | An explicit source grant. Fields are `scope`, `authority`, `rights-version`, optional `expires-at` and `allow-exceptional-membership`, and `approved-artifacts` mapping version to lowercase SHA-256. One source per scope. Authoritative grants require expiry and a populated artifact map. |
| `SENTINEL_IMPORT_ROOT`, `SENTINEL_IMPORT_FILE`, `SENTINEL_IMPORT_SHA256` | `var/reference-import`, blank basename, blank SHA. CLI imports one by explicit name and digest. The service profile never scans the root. |
| `sentinel.imports.maximum-bytes`, `maximum-slices`, `maximum-actions`, `transaction-timeout` | 4 MiB, 24 slices, 512 actions, 60 s per transaction. Validation caps these at 16 MiB, 96 slices, 2,048 actions and 300 s. Bounds protect parsing and publication. |
| `sentinel.provider.live-enabled`, `sentinel.messaging.enabled`, `sentinel.bss.enabled` | All false. A true value fails SNT-01 startup. |
| `sentinel.messaging.topic-prefix`, `consumer-group` | `sentinel.reference` and `sentinel-reference`. Configure dedicated names when the transport is implemented. |
| `sentinel.bss.base-url`, `consumer-id` | URL unset and `sentinel`. A supplied URL must use HTTPS and omit credentials, query and fragment. Reserved for the SNT-02 consumer. |

Use normal Spring external configuration for typed keys. Source maps belong in external YAML with an explicit version key under `approved-artifacts`. An example showing object shape, with deliberately incomplete values, is in the [import specification](REFERENCE_IMPORT.md).

| Profile | Effect |
| --- | --- |
| Default | Reference API plus health probes. No sources are registered. Startup opens only the configured database connection. |
| `local` | Adds the `demo-fixture` source. It intentionally contains synthetic authority only. |
| `integration` | Provides the same synthetic scope for testing in disposable PostgreSQL. |
| `import` | Runs the local import or audit command as a non-web process and then exits. Pair with `local` for the repository fixture. |

Deploy the application with distinct environment-specific roles and secrets, with bounded container memory and CPU based on the environment. The development Compose file starts only Sentinel PostgreSQL on a loopback port with a separately named volume. The application runtime image is built from a Maven jar. Metrics include `sentinel.reference.imports`, `sentinel.reference.import.duration` and `sentinel.reference.queries` with bounded outcome/status tags, as well as the standard JVM and database pool metrics. Structured logs use ECS and import summaries emit IDs, statuses and counts. Keep bearer headers, raw JSON, restricted artifacts and secret-bearing JDBC addresses out of logs.
