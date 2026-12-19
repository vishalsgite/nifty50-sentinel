# Consolidated acceptance matrix

| Scope | Disposition | Evidence and boundary |
| --- | --- | --- |
| Baseline and source custody | Complete | Verified reviewed main and SHA-256. PDF and prior evidence preserved. |
| Technical large traversal | Implemented and independently checked in materialized-cut fixture | 2,305 exact expected successor cuts across 25 pages. Actual many-session automatic input workload remains separate. |
| Financial large traversal | Implemented and independently checked in materialized-cut fixture | 2,401 exact expected successor cuts across 26 pages. Excluded 350 wrong-context and 75 earlier reporting-period cuts. All accounting and listing combinations are not qualified by this test. |
| Worker claim publication | Implemented and independently checked | Expiry, reacquisition, generation change, unchanged-input semantic revisions, read invalidation and replay after persistence checked. The final integration run also passed actual calculation deadlock and disconnect recovery. |
| Eligibility and legacy fallback | Partial | Immediate pending-work gate, revalidation of source evidence, current-only policy selection and scoped invalidation. Complete automatic authority changes/withdrawal, persisted terminal and purge populations remain open. |
| Owned-source obligation reconciliation | Partial | Exact catch-up for 51 pre-activation financial filings and one previously witnessed historical result, with retained source markers. Live/price grant-gap reconciliation and combined terminal completeness remain open. |
| Input lineage and operational deduplication | Partial | Live source scope plus security/listing and bucket/revision. Fenced append checks semantic result alongside input IDs and shorter retention. Replay and source conditions use monotonic knowledge. |
| PDF deterministic mathematical requirements | Partial | Qualified synthetic annualization and synchronized variance ratios exercised by independent arithmetic oracle. Full automatic session ratio/revision and historical-window corpora require further verification. |
| Original SNT-04 and technical catalogue | Partial | See definition ledger. Multi-session regular and special-session baselines, online relative/peer and missingness matrices need complete populations. |
| Original SNT-05 and financial catalogue | Partial | 176 of 258 definitions with independent comparison evidence, including 149 in Decimal and 27 additional hand-derived cases. Current-scope earnings, historical valuation percentile and sector-relative feature assembly remain open. |
| Packaged all-50 and recovery | Partial | 119 default and 11 isolated tests passed. All-50 source and calculation checks passed. See the packaged report for exact fault and dependency boundaries. |
| Concurrent performance | Fail / partial verification | At 250/sec, acquisition-only p99 was 186.98 ms. Technical, technical/financial and full analytics measured 268.36, 255.82 and 299.35 ms. All 20 rate/mode trials reconciled. [Matched evidence](PERFORMANCE_ROOT_CAUSE_AND_REMEDIATION.md) |
| Source rights and predictive validation | External / later phase | Production GMIE, live providers, officially qualified market authority, and SNT-07–11 are separate gates. |

[SNT-04R](../snt-04r-05r/SNT_04R_ACCEPTANCE_MATRIX.md) · [SNT-05R](../snt-04r-05r/SNT_05R_ACCEPTANCE_MATRIX.md) · [Quantitative addendum](../snt-04r-05r/QUANTITATIVE_ADDENDUM_ACCEPTANCE.md) · [Entry decision](SNT_06_ENTRY_DECISION.md)


## Closure request crosswalk

| Sections | Implemented and checked | Open qualification or implementation |
| --- | --- | --- |
| 1?2, 17?20 | Baseline and PDF custody, retained evidence checksums, published closure inventory and explicit SNT-06 block | The predecessor and PDF acceptance ledgers remain authoritative for the open rows below. |
| 3?4 | Reproduced both selection caps and verified exact successor populations and intermediate restart on owned PostgreSQL | Package the larger source-level scenario and extend the applied financial action, withdrawal and mixed-window combinations. |
| 5 | Current-result read guard, exact source revalidation and removal of implicit legacy fallback | Complete push-driven invalidation and terminal accounting for authorization, reference, calendar, expiry and purge events. |
| 6?7 | Current claim enforced on result commits, fenced continuation, history and financial source-marker catch-up | Reconcile LIVE/PRICE missed-grant source commits and retain terminal outcomes across expiry and purge. |
| 8 | Scoped live identities and semantic deduplication | Complete revision traces for long-session changes to all material authorities. |
| 9 | Synthetic daily and full-session annualization plus three synchronized variance ratios | Qualify package-generated ratios with all 50 and automatic late session corrections. |
| 10 | Live 1m/5m/15m, quotes/book, and reference comparisons with appropriate fixture inputs | Earlier-session baselines and sustained automatic cross-sectional inputs. |
| 11?12 | Independent accounting, valuation and sector fixtures; deterministic surprise and valuation comparison primitives | Durable expectation, historical valuation and peer cohort assembly; not all sector and irregular fiscal scenarios independently scored. |
| 13?15 | Matched rate runs, independent observer reconciliation, measured SQL trigger overhead and set-based remediation | Treat the observed 250 ms misses and unfinished work as failures; no full sustained market-day or replicated-infrastructure coverage. |
| 16 | Sealed application and authenticated all-50 reads plus targeted crash, deadlock, disconnect and compound pause | Full source/purge/restart matrix, active traffic completion and large end-to-end correction cohorts. |

The [SNT-04R/05R-C.1 consolidated acceptance](../snt-04r-05r-c.1/CONSOLIDATED_ACCEPTANCE.md) records subsequent revisions, tests and remaining requirements.
