# SNT-04R acceptance matrix

The [underlying SNT-04 matrix](../snt-04/ACCEPTANCE_MATRIX.md) retains the original evidence. The table below addresses the numbered requirements independently of real-data prerequisites.

| Original requirement | Disposition | Code, verification and remaining engineering |
| --- | --- | --- |
| 1–4 Scope, entry, independence and prior failures | Pass | Exact reviewed Git baseline, preserved checksums and owned storage. [Findings](SNT_04R_05R_INDEPENDENT_FINDINGS.md) |
| 5 Inputs and point-in-time semantics | Partial | `TechnicalAssembly` uses separately qualified live and historical queries and same-target-date latest-slot checks. Broader reference, calendar and inactive/security succession fault populations remain. |
| 6.1 Price action | Partial | `TechnicalEngine` state and the Decimal references exercise returns, price levels and opening range. Official previous close requires authority. |
| 6.2 Trend and momentum | Partial | The existing anchored Decimal math and replay verify EMA, MACD, RSI and ADX. Full live recursive state over long histories and process interruptions remain open. |
| 6.3 Volatility | Partial | Decimal populations now cover daily 5/10/20/30/60 and completed-session RV across 1m/5m/15m. Qualified annualization and synchronized variance ratios remain open. |
| 6.4 Volume and liquidity | Partial | All-50 same-slot baselines and selected price-volume proxies have fixture evidence. Live snapshots withhold exact interval volume because source boundaries are unproved. |
| 6.5 Cash book | Partial | `Microstructure` accepts only eligible same-snapshot depth and exposes explicit failures. Locked and crossed prices are withheld. All-50 packaged persisted live-minute books have independent checks. Exhaustive snapshot verification remains open. |
| 6.6 Cross-sectional and statistical | Partial | `RelativeMath` has independent pair and rank fixtures. Mature synchronized benchmark and peer result dispatch is open. |
| 6.7 Session sampling | Partial | Snapshot diagnostics and calendar expansion retain bounds. Authority, halt, closed market and exception populations need wider independent tests. |
| 7 Multi-timeframe | Partial | Packaged live flow produced 50 results on each 1-, 5- and 15-minute interval. Daily math and historical daily source are supported. Snapshot-derived daily aggregation remains open. |
| 8–9 Incremental execution and revisions | Partial | V8 work leases and generation fencing, input-dated technical variants and three live successor revisions from one late accepted observation. Missing-bar and historical successor cases passed. Full reference, calendar, large replay populations and expiry propagation remain open. |
| 10–11 Explanation and deployment | Partial | Bounded authenticated explanation and opt-in synthetic settings are implemented. The Installer inventory documents V8. |
| 12 Independent numerical work | Partial | Retained 105 daily windows and additional independent intraday comparisons. See the [calculation ledger](COMPLETE_CALCULATION_COVERAGE_LEDGER.md). |
| 13–14 Capacity | Partial | Packaged all-50 count and acquisition control are independently visible. See [matched evidence](MATCHED_CONCURRENT_PERFORMANCE.md). |
| 15 Restrictions | Pass | Synthetic acquisition, no trades or changes to upstream repositories. |
| 16–17 Verification and deliverables | Partial | Regression, release and immutable reports are available. Items above retain their test boundaries. |
| 18 Final report | Partial | See [findings](SNT_04R_05R_INDEPENDENT_FINDINGS.md), [pipeline](OPERATIONAL_PIPELINE_QUALIFICATION.md) and [durability](RECOVERY_AND_DURABILITY_REPORT.md). |

**SNT-04R partially verified. Independent re-review and remaining engineering are required.**

[Quantitative addendum acceptance and SNT-06 prerequisite](QUANTITATIVE_ADDENDUM_ACCEPTANCE.md)
