# SNT-01 acceptance matrix

`PASS` denotes engineering evidence in the specified isolated or synthetic scope. `BLOCKED` denotes an unresolved release prerequisite. `NOT APPLICABLE` covers later phase or separately authorized activities. [Test results and reproduction](TEST_EVIDENCE.md) [Open release gates](../project/KNOWN_LIMITATIONS.md).

| SNT-01 requirement | Status | Evidence and scope |
| --- | --- | --- |
| 1 and 2 · Independent foundation, pinned starting point and preserved research | PASS | Sentinel application and local Git baseline `30e20c810535269c97e02b9219fb753c8e830724`. All twelve research documents verified unchanged against the baseline Git tree. |
| 3 · Existing platform reference and service boundaries | PASS | Pinned BSS, MBDC, QFAE and GMIE component crosswalk. Adapted identity, precision and evidence patterns. Zero upstream writes. [Reuse](PLATFORM_REUSE.md). |
| 4 · Java 21/Maven/Spring Boot, PostgreSQL/Flyway, local/integration profiles | PASS | Maven clean build, empty DB migration from V1/V2, restart/idempotence, typed invalid startup, dedicated database guard and TimescaleDB compatibility. [Schema](DATABASE.md) [Results](TEST_EVIDENCE.md). |
| 4 · Packaging, runtime visibility, logs and metrics | PASS | Boot jar and non-root image. HTTP liveness and readiness verified with database available/unavailable. Gated Micrometer read and structured logs. [Results](TEST_EVIDENCE.md). |
| 4 · Kafka and BSS integration boundaries | PASS | Sentinel-only configuration namespaces. Enabling any live provider, BSS integration or messaging fails SNT-01 startup. Future network adapters excluded. |
| 5 · All-50 identity, history and validity | PASS | Exact synthetic cohort and active cash mappings, two listings sharing a security, addition/removal, symbol alias, suspension, security/ISIN succession, token reuse and pre/post cut tests. [API](REFERENCE_API.md). |
| 5 · Real effective membership and calendar | BLOCKED | Source rights and an independently reconciled dated roster, cash listing mappings and calendar remain G1/G3/G5. Engineering entry accepts synthetic scope. |
| 6 · Weight storage, precision, completeness and validation | PASS | Exact free-float and bounded rounded weight policies, raw decimal closure, missing/invalid/negative/conflict/stale output, full and partial coverage with no scaling and rebalance boundaries. [Conventions](NUMERICAL_TEMPORAL_CONVENTIONS.md). |
| 6 · Licensed current/historical weight and divisor inputs | BLOCKED | Rights and source availability remain G1/G3/G5. No real divisor, weights, prices or financial facts were inferred. |
| 7 · Corporate actions and revision semantics | PASS | Structured body, action kind/status, issuer/security, announcement/publication/effective/ex/record clocks and immutable earlier revisions. Late withdrawal, predecessor and removal/rewrite tests. |
| 7 · Price adjustment and historical market training corpora | NOT APPLICABLE | SNT-03 and later authorized work. |
| 8 · Reference intake, provenance and audit | PASS | Versioned local JSON, strict parser, bounded bytes, manifest, digest, source approval, atomic record accounting, stage outcomes and idempotent exact replay. [Import](REFERENCE_IMPORT.md). |
| 8 · Recovery and isolation in adverse conditions | PASS | Malformed/checksum/path/version failures, transaction rollback, post-commit interruption, expired pending candidate and concurrent candidate tests. Prior snapshot retained. |
| 9 · Configuration and disabled startup | PASS | Typed settings and safe default runtime. Range, flag, storage identity, bearer and URL validation. No hardcoded market cohort, environment addresses or credentials. [Configuration](CONFIGURATION.md). |
| 10 · Read-only v1 reference contract | PASS | All route families, authorization, typed status plus qualification, source lineage, common cut, and error wire tested through HTTP or stores. |
| 11 · Frontend reference identity and lineage | PASS | Company/issuer/security/listing/sector provenance and weight components support future financial, technical, news, attribution and results views. |
| 11 · Frontend application, forecasts and company/sector news | NOT APPLICABLE | Those are separately owned work. SNT-01 exposes only reference contracts. |
| 12 · Numerical and temporal correctness | PASS | Exact independent decimal fixtures, microsecond UTC/IST boundary checks, closed-open windows and exclusive knowledge cutoff, correction and revocation behavior. |
| 13 · Unit, isolated SQL/API, package and protection tests | PASS | See actual test counts and measured package results. Cases include repeat migration, eligibility, corrections, partial coverage, invalid startup, no synthetic promotion and transaction recovery. [Results](TEST_EVIDENCE.md). |
| 14 · Performance and capacity characterization | PASS | Indexed token, identity, cut and sector query paths, timed repeat query workload and import on the fixture, concurrent readers and a container resource sample. Scope is reference-only. |
| 14 · 250 observations/sec, 250 ms durable visibility and predictive skill | NOT APPLICABLE | Acquisition, high-rate persistence and forecasting qualification are later work. |
| 15 · Documentation and Git publication | PASS | SNT-01 docs and tracker, private repository, fast-forward publication, preserved SNT-00 tree and verified local/remote equality. |
| 16 · No broker authentication, acquisition, purchases, trading or upstream mutation | PASS | Fixture-only tests and owned isolated PostgreSQL, internal Docker packaging network and no live provider code. Scope inspections and protection tests are in the evidence. |
| 17 · SNT-02 prerequisites and phase boundary | PASS | Exact entry and separately approved real activation prerequisites recorded. [Handoff](SNT_02_HANDOFF.md). |
| 17 · Real SNT-02 activation and later releases | BLOCKED | G1/G2/G3/G5/G8 for real acquisition. Operational GMIE, predictive and downstream gates G6/G7/G9 remain open for their respective phases. |

The selected phase disposition is scoped to broker-free SNT-02 engineering once separately authorized. [Phase tracker](../project/PHASE_EXECUTION_TRACKER.md).
