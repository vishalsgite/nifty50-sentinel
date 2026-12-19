# SNT-05 acceptance matrix

| No. | Requirement | Disposition | Evidence and remaining gate |
| --- | --- | --- | --- |
| 01 | Baseline, phase naming and checkpoints | PARTIAL | Verified released SNT-03 and the actual SNT-04 implementation parent. The owner authorized publication of code and sanitized evidence to the public repository during the recovery. [Checkpoint](EXECUTION.md) |
| 02 | Independent Sentinel ownership and no upstream modifications | PASS | Java 21, PostgreSQL and Sentinel ledger. No S1, S2, BSS or GMIE runtime dependency. |
| 03 | Source feasibility, cost and authority | PARTIAL | Public source class review. Entitlement, exact cost and contracted operational endpoints require an owner-approved source decision. |
| 04 | Actual source, authorization, collection and training | BLOCKED | Each source needs rights plus per-template dated evidence. Mandatory real gates remain open. |
| 05 | Financial issuer, sector, source, scope and decimal model | PASS | Typed synthetic V1, exact INR normalization and immutable filing/fact revisions. Multi-class and dated FX require additional source policy. |
| 06 | Parsing, validation, atomicity and replay | PASS | Bounded V1, audited rejection, exact replay and durable restart tested in PostgreSQL. |
| 07 | Temporal cut and revision correctness | PASS | Fixture tests prove strict availability/witness, later knowledge correction and preservation of previous point-in-time results. Prepared valuation withholds a price witnessed exactly at the knowledge cutoff. |
| 08 | Fiscal periods, derived quarters, TTM and comparability | PARTIAL | Implemented regular quarter, YTD, half, year and compatible TTM. Irregular fiscal histories, reclassifications and exhaustive accounting cases remain. |
| 09 | Profitability, growth, balance sheet and efficiencies | PARTIAL | Calculations and source facts are available with typed failures. Full numerical and issuer economic qualification remain. |
| 10 | Cash flow, per-share and corporate actions | PARTIAL | Gross capex/FCF proxy, EPS, cash metrics and selective share adjustment. Specific action economics and full reconciliations remain. |
| 11 | Dynamic valuations | PARTIAL | Fixture capitalization, EV bridge, positive multiples, signed yields and independent negative-denominator checks. Comparable historical and sector-percentile inputs remain unqualified. |
| 12 | Sector coverage | PARTIAL | Registry and fixture outputs across 14 sector profiles. Each requires real definition evidence and independent oracle coverage. |
| 13 | Earnings and disclosure timeline | PARTIAL | Strict release, provenance, freshness, selected revisions and expectation helper. Persistent source schedule, comparable guidance and expectations remain open. |
| 14 | Cadence and concurrency | PARTIAL | Immutable preparation and same-cut repricing, two default workers and one per-cut write. Automatic worker refresh and full simultaneous acquisition qualification remain. |
| 15 | Explainability and revision links | PARTIAL | Owned bounded API and formula, original evidence and successor linkage. Per-metric minimal proof and HTTP fixture end-to-end gates remain. |
| 16 | Revision, restart, durable replay and rollback | PARTIAL | Concurrent database imports, cut repair visibility and restart pass. Committed filing, fact and audit identities survived controlled PostgreSQL crash recovery. Automatic transitive scheduling, missing-input correction repair and fault-injected deadlock/connection recovery remain. |
| 17 | Independent accounting oracles | PARTIAL | The expanded Decimal reference covers 57 definitions across all 50 plus hand-calculated assertions. Independent expected outputs are still needed for remaining supported definitions. |
| 18 | Representative all-50 qualification | PARTIAL | 600 varied statements in memory and 50 SQL imports; restatement and restart tested on owned SQL. Joint acquisition/financial/technical workload and full issuer action timelines remain. |
| 19 | Concurrent performance and capacity | PARTIAL | Measured isolated arithmetic and SQL import. Matched 50/100/250/burst, combined visibility and full operational performance remain open. |
| 20 | Deployment, safeguards and Installer inventory | PARTIAL | Default-off fixture config, additive V7 and migration/restart evidence. Automated custody policy and installer integration are outside completed qualification. |
| 21 | Strict zero trading and scope boundaries | PASS | Broker-free tests and public documentation review. No external acquisition, broker connection or trading. |
| 22 | Applicable regression | PASS | 102 clean package tests and two targeted PostgreSQL integration tests in the recovery run. Earlier qualification evidence preserved. |
| 23 | Evidence, tracker, release and visibility | PARTIAL | Docs, immutable checkpoints and checksums retained locally. The owner authorized the public audience. See the shared recovery report for the release checkpoint. |
| 24 | Predictive value, downstream release and production scope | NOT APPLICABLE | Later roadmap gates. No forecasting or upstream production activation was exercised. |
| 25 | SNT-06 entry | BLOCKED | Independent combined SNT-04/SNT-05 review and explicit new-phase authorization pending. [Handoff](SNT_06_HANDOFF.md) |

**SNT-05 PARTIALLY VERIFIED — SPECIFIC REMEDIATION REQUIRED**
