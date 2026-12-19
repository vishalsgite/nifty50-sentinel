# SNT-05R acceptance matrix

The [underlying SNT-05 matrix](../snt-05/ACCEPTANCE_MATRIX.md) retains the original evidence. The [definition-by-definition ledger](COMPLETE_CALCULATION_COVERAGE_LEDGER.md) identifies the checked outputs and the unsupported cases.

| Original requirement | Disposition | Code, verification and remaining engineering |
| --- | --- | --- |
| 1–3 Scope, baseline and independence | Pass | Financial facts, prices, calculations, work and results remain owned by Sentinel. No upstream changes. |
| 4 Authority and feasibility | External | Synthetic work only. Source rights, issuer templates and contracted authority remain [external gates](EXTERNAL_QUALIFICATION_REGISTER.md). |
| 5 Financial identity and units | Pass in fixture scope | Typed reporting context, exact INR normalization, witnessed issuer binding and original lineage. Actual dated FX and multi-class economics remain gated. |
| 6 Imports | Pass in fixture scope | Packaged authenticated filings for 50 distinct issuers, atomic fact and work creation, separate witness, prior rollback and replay evidence. |
| 7 Causal correctness | Partial | `FinancialPeriods.asOf`, witnessed SQL selection and exclusive price witness tests. Date-only restatements, expired prepared inputs and wider direct-path negatives remain open. |
| 8 Periods and TTM | Partial | Quarter, fiscal YTD, half, year and TTM are implemented for regular compatible periods. Irregular periods and exact reconciliation beyond the supported templates are open. |
| 9.1–9.6 Fundamental mathematics | Partial | In-memory 50-issuer and Decimal evidence covers selected profitability, growth, balance, solvency, cash flow and per-share outputs. Remaining definitions and action combinations are listed separately. |
| 10 Dynamic valuation | Partial | Packaged automatic repricing and pre-split quote rejection passed. Historical percentile, sector comparison, broader action semantics and coherent free-float revisions remain open. |
| 11 Sector handling | Partial | Sector applicability is versioned in `SectorMath`. Independent expected outputs and faithful fixtures remain incomplete for many sector-specific definitions. |
| 12 Disclosure and events | Partial | Witnessed release and pre-event expectations helper. Qualified guidance, persistent expectations and novelty pipeline remain open. |
| 13 Cadence and efficiency | Partial | Configurable whole-second price cadence and durable opt-in dispatch. Long-run backlog and resource bounds at matched rates remain open. |
| 14 Provenance and explanation | Partial | Stable formula and issuer evidence with bounded result reads. Minimal per-metric lineage and complete packaged financial explanation coverage remain open. |
| 15 Restatement and durability | Partial | Packaged filing restatement linked a successor valuation at the original market cutoff. Financial versioning and automatic replay cover up to the latest 256 retained cuts per issuer. Durable continuation beyond that batch remains open. Full date/authority changes, withdrawals, transitive missing-field cases and compound failure tests are open. |
| 16 Independent verification | Partial | Fifty-issuer oracle checks value plus presence, unit, version and reason for 110 definitions. See the [calculation ledger](COMPLETE_CALCULATION_COVERAGE_LEDGER.md). |
| 17 All-50 | Partial | Packaged all-50 filings and valuation subjects plus prior in-memory accounting corpus. All required accounting profiles, corporate actions and combined historical operation remain open. |
| 18 Matched capacity | Partial | See [control and analytical measurements](MATCHED_CONCURRENT_PERFORMANCE.md). |
| 19 Installer and custody | Partial | Additive V8, validated worker settings and preserved prior tables. [Installer inventory](INSTALLER_CALCULATION_WORK.md) |
| 20 Scope restrictions | Pass | No broker authentication, real provider acquisition or trading. |
| 21–23 Regression, required evidence and report | Partial | See the [pipeline report](OPERATIONAL_PIPELINE_QUALIFICATION.md), [durability report](RECOVERY_AND_DURABILITY_REPORT.md) and [findings](SNT_04R_05R_INDEPENDENT_FINDINGS.md). |

**SNT-05R partially verified. Independent re-review and remaining engineering are required.**

[Quantitative addendum acceptance and SNT-06 prerequisite](QUANTITATIVE_ADDENDUM_ACCEPTANCE.md)
