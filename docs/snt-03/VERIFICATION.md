# SNT-03 verification

Entry `3c5a544d7b0ea8a356f39f7bf5230f92ea59baac` matched the clean permanent checkout and private GitHub main. Source changes were developed in an isolated local checkout. The earlier four migrations and SNT-00 through SNT-02L evidence were preserved.

| Executed check | Result |
| --- | --- |
| Java 21 `mvn -B -ntp -o clean verify` | 85 passed, including nine history test methods. The package contains the new migration and historical feature-switch defaults. Boot JAR SHA-256 is `e8226e201664d2ad79d901e27720a913d48cccfb392d09c4cf14f2b15dc0e7f5`. |
| Isolated PostgreSQL 16.15 / TimescaleDB 2.31.0 `mvn -B -ntp -o -Ppostgres-it '-Dtest=HistoryPostgresIT,ReferencePostgresIT#realMigrationRestartAndReadOnlyHttpContract' test` | 7 passed, including the new HTTP-to-SQL paths, 50 cash reference members, concurrency, dated identifier succession, actual transactional failure and the existing reference restart entrypoint. |
| 365-day fixture repeat of the corpus performance test | 1 passed. 50 issuers with 260 daily sessions and one minute session. Full set equality across 31,750 historical IDs. |
| Fault reproduction | PostgreSQL produced SQLSTATE 40P01 and 57P01 inside the isolated historical completion path. Hikari replaced the broken connection. No partial durable result survived either fault. The safe repeat of the exact fenced payload committed and witnessed two exact rows. |
| BSS, provider and security | Loopback only. Negative cases cover nonlocal origins, redirects, absent/expired/changed generation, HTTP 429, transient failure, total request deadline and strict body/row validation. No actual provider or credential request or external retention took place. |

Reference and historical fixtures ran in separate, deliberately owned schemas. The broker-free architecture needs no operational S1, S2, BSS or GMIE service. Timings, storage, exact counts and overlap results are in the [performance record](PERFORMANCE.md). All checks above use fixture data and isolated service state.

To reproduce, provide `SENTINEL_HISTORY_IT_DB_URL` for a dedicated loopback `sentinel_snt03` database, and the matching environment user/password. The default regression in the table uses `SENTINEL_IT_DB_URL` for an independent loopback database named `sentinel_it_<12 hex digits>` and its matching `SENTINEL_IT_DB_USER` and `SENTINEL_IT_DB_PASSWORD`. Supply an isolated Kafka 3.9 loopback bootstrap at `SENTINEL_HISTORY_IT_KAFKA` for concurrent committed-Kafka evidence. Run the longer case using `-Dtest=HistoryPostgresIT#all50CorpusPerformanceAndExactIdentitySetsWithConcurrentLiveSql -Dsentinel.history.dailyRangeDays=365 -Dsentinel.history.metrics=target/snt03-performance-year.json`. Use an isolated TimescaleDB PostgreSQL 16 image with the extension enabled, labelled fixture storage and a fresh generated schema. Startup and cleanup stay scoped to the created test resources. [Existing isolated fixture setup patterns](../../scripts/verify-snt-02.ps1)
