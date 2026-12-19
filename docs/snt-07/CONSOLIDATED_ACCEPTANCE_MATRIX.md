# SNT-07 acceptance for independent review

The synthetic observed basket is an implementation candidate. The original [G1 through G9 requirements](../snt-00/ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md) and [roadmap](../snt-00/IMPLEMENTATION_ROADMAP.md) retain their release scope.

| Requirement | Evidence and decision | Boundary |
| --- | --- | --- |
| A.1 predecessor selection | Reproduced by aggregate inspection of the precise prior database. All 50 1m and 5m references were stale. [Clocks](SYNCHRONIZED_COMPANY_STATE_QUALIFICATION.md) | No age allowance changed. |
| A.2 synchronized input | Packaged PASS for 50 eligible prices, 50 references per grid, 50 financial, 50 direct and three represented sectors. Each technical payload contains numbers and missing measures. | Three snapshot packets per member in B. No complete retail trade volume or daily history inferred. |
| A.2 warmed input | Independent 21-session, 50-name, three-grid calculation and warmed synthetic basket with 20 return samples. [Oracles](QUANTITATIVE_TRACEABILITY_AND_ORACLES.md) | Complete multi-session storage and materialized RVOL corrections through Kafka remain unqualified. |
| A.3 and A.4 coverage and causality | Reference fractions, floated weights, independent counts, clock and segment guards, M1 through remaining-session policy tests, skew and missingness. | Historical analytics. Source age and downstream availability are separate. Cross-plan atomicity is unproved. |
| B.1 to B.3 authority and benchmark | [Tier arithmetic](BASKET_MATHEMATICS_AND_AUTHORITY_TIERS.md) tested for A through D, 51 prefix masks per tier, two-company example, unequal all-50 Decimal panel. Packaged Tier A only. | No extrapolation to rounded real weights or unapproved corporate actions. |
| B.4 and B.5 | [Company and sector accounting](CROSS_SECTIONAL_AND_SECTOR_INTELLIGENCE.md), contribution conservation, direction, participation, pressure, concentration, rank and dispersion. | Observed sector ranking only. Multi-window rank changes and fitted factor diagnostics remain unqualified. |
| B.6 dependence | [Common panel](COVARIANCE_AND_DEPENDENCE.md), company, sector, index and cross-sector comparisons, PSD, cancellation and zero variance. | Short packaged panel is a wiring check. No predictive covariance calibration. |
| Enrichment | Exact independent references and independent market-only read through recipient revocation. | Schema-faithful local TLS. Actual packaged GMIE and upstream rights remain gated. |
| Durable state | [Contract](BASKET_STATE_CONTRACT.md) and [publication](POINT_IN_TIME_CORRECTION_AND_RECOVERY.md). Exact replay, stale predecessor, replacement, withdrawal, historical read and restart. | On-demand revisions. No continuous current-use projection, exhaustive rebalance replay or power-loss qualification. |
| G5 real index and rights | OPEN | Need approved real reference, divisor, cash, index, calendar, licensing and at least 20 qualified paired sessions. Tier A level residual p95 at most max(1 point, 1 bp) and interval p99 at most max(2 points, 2 bp). |
| G8 timing | Prior A13 FAIL and both 150 ms targets unqualified. [Scoped observations](evidence/integrated.json) | No capacity rerun or change to the combined 250 ms p99 budget. |
| G7 / later phases | [Market-only fixture handoff](SNT_08_HANDOFF.md) | No prediction, predictive effectiveness, live entitlement or production authorization. |

## Reproduction

Use Java 21, Maven, Python 3 and the locally pinned TimescaleDB and Kafka Docker images. Run [RUN_SYNCHRONIZED.ps1](RUN_SYNCHRONIZED.ps1) under a permitted PowerShell execution environment. It uses the original isolated bootstrap with distinct SNT-07 names and stops only the created containers. Stopped storage is retained. For a running isolated fixture, [AUDIT.sql](AUDIT.sql) returns aggregate clocks and dispositions with the fixture schema first on the search path.

The commands are `mvn -B -ntp -o clean verify`, `python scripts/snt07_oracle.py`, `python scripts/snt05_oracle.py` and `mvn -B -ntp -o -Ppostgres-it "-Dtest=CompanyIntelligencePostgresIT,CalculationClosureIT#completedSourceRequeuedForWithdrawalHasFourNewOutcomes+syntheticWithdrawalKeepsHistoricalViewAndDispatchesEvenAfterGrantAbsence+historicalWindowsRetainTheEarliestDirtyCutWhenTheirEndCoalesces,PackagedAcquisitionITCase#synchronizedCompanyBasket" test` with the isolated environment. Direct execution of the script file was disabled by the local PowerShell default during B. The commands ran from the shell with the isolated fixture bootstrap. No machine policy or certificate store was changed. The package uses synthetic TLS material scoped to the child process. No upstream application was launched or modified.

## Review checkpoints

| Revision | Population |
| --- | --- |
| 08812c22499f39772838564b1fc2f44c5b8e4025 | [A](evidence/company.json). Two prints per company. Automatic 50 by three reference checks. |
| 3a72cabba08827d82ed8665519b53b25ee99d6bb | [B first integrated run](evidence/integrated.json). Three prints per company, three profiles, linked index revision, withdrawal and restart. |
| 73ebbfb4cf27e31d38f22d1cc12e4cb31f8c0c9a | [Extended withdrawal failure](evidence/withdrawal-failure.json). A correct partial basket coexisted with two absent completion records. This result remains failed. |
| c1f642b7a5c5f4aa95fc5887b617be5d6bc959e8 | V23 fixes reuse of an already recorded source generation. The first draft of the additional regression failed compilation due to a mislocated wait helper. The corrected tests use the packaged fixture helper. |

The complete default regression passed 136 tests. A separate isolated PostgreSQL run passed 31 tests using `mvn -B -ntp -o -Ppostgres-it "-Dtest=CalculationClosureIT,ReferencePostgresIT,FinancialPostgresIT" test` with the PostgreSQL environment from the package bootstrap. This includes 13 calculation tests, 14 reference tests and four financial tests. Three calculation cases overlap with the packaged suite. Do not sum repeated tests as distinct coverage.

The [source oracle](RECONCILE.sql) independently assigns three grids by offset from the declared segment open and two-second repricing by UTC epoch. Bidirectional EXCEPT ALL checks compare kind, target, interval, cut, source ID and disposition, preserving multiplicity. A completed packet withdrawal adds one applicable repair per target. The issuer comparison separately checks exact filing subjects. Use only the declared 150-packet synthetic schema with no ties on exchange time per listing. The aggregate counts expose no individual quote payloads.

## Final sealed evidence

[Final aggregates and artifact SHA-256](evidence/results.json) and [checksums](evidence/SHA256SUMS) apply to c1f642b7a5c5f4aa95fc5887b617be5d6bc959e8. All five selected integration tests passed. The final three-print workload witnessed and matched all 150 SQL and Kafka source IDs. Before withdrawal there were 250 LIVE, 150 PRICE and 50 financial completions plus 200 LIVE supersessions. Withdrawal of the largest floated name added three LIVE and one PRICE completions. Each affected target retained both acknowledgements. The two-sided source comparison found zero missing and zero unexpected outcomes among 604 market obligations and 50 issuers. No work rows remained at inspection.

The independent index moved +27 points while 50 constituents contributed +25. The +2 residual changed to +3 following a correction and became unavailable on index withdrawal. The later market withdrawal left 49 names contributing +24.25 points, with 3.004334659462% floated weight missing. The original authorized revision remained intact. Revocation suppressed the GMIE view and left market-only reads intact.

At 12:55:00 UTC on 19 December 2026 the final technical witness followed the market boundary by 12.585222 s. The company input freeze followed by 12.639735 s, company publication by 23.305843 s and basket publication by 24.669685 s. Basket assembly through first read took 1,425.847 ms. These are individual functional observations. The separate dependency regression overlapped the early part of this run. Resource observations are point samples only. No p99 or causal latency comparison is supported. The original sustained failures remain in the [prior ledger](../snt-06r/PERFORMANCE_DEFERRED_LEDGER.md).
