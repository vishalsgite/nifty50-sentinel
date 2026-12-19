# Installer and roadmap boundary

| Item | Contract |
| --- | --- |
| `V12__reconcile_calculation_obligations.sql` | Adds LIVE and PRICE checkpoints, registration custody, grant-instance checking, dirty ranges and a logical work outcome ledger. Uses existing market outbox and PostgreSQL. |
| `V13__financial_expectation_evidence.sql` | Adds structured synthetic expectation evidence. The provider carries publication time, and Sentinel independently timestamps receipt and durable witness. Explicit withdrawal leaves the audit identity, invalidates dependents and blocks reads. |
| `sentinel.calculations.market-reconcile-page` | 256 outbox rows per lane per poll by default, permitted 1?1,024. Each page is atomic. |
| `sentinel.calculations.live-history-days` | 30 calendar days by default, permitted 0?31. Selects the existing compatible live source only. Actual retained sessions and source rights determine availability. |
| `sentinel.financial.valuation-history-minimum` and `sentinel.financial.valuation-history-maximum` | 5 and 64 by default. The maximum is limited to 256 and the minimum is at least two. Uses prior witnessed price/earnings results with a matching period, listing, edition, actions and calculation contract. |
| Grant lifecycle | First registration creates a default configured synthetic grant. A subsequent process start cannot restore a deleted or expired authorization. Restoring or changing a grant is an explicit authorized installer operation. |
| Financial API | Synthetic operator intake and withdrawal are at `/api/v1/financial/expectations`. Authenticated `/api/v1/financial/sector-comparison` accepts a proposed cohort of at most 20 other issuers at the same cut. It validates effective sector, accounting basis and current evidence. |
| Source rights | Market and financial workers still require the authorized synthetic fixture settings. No new service or S1 dependency. |

| Requirement | Disposition | Ownership |
| --- | --- | --- |
| Independently sourced NIFTY level and timestamp authority | EXTERNAL SOURCE OR LIVE QUALIFICATION GATED | The current FULL path resolves the 50 cash listings and supplies no authorized NIFTY index observation. The relative-return contract still requires independent matching grid, point-in-time evidence and strict training cutoff. Sentinel's NIFTY source must be separately qualified under SNT-01/03 and the original rights matrix. |
| Synchronized all-50 and peer cohort, weighted breadth, attribution, index reconstruction and dependence | EXPLICITLY ASSIGNED TO A LATER ORIGINAL ROADMAP PHASE | SNT-07. The current financial route computes the deterministic comparison only for a supplied, evidence-checked set. |
| Historical corpus for empirical features and labels | EXPLICITLY ASSIGNED TO A LATER ORIGINAL ROADMAP PHASE | SNT-08. Requires the point-in-time versus retrospective coverage and maturity controls. |
| Predictive models, inference and lane C serving | EXPLICITLY ASSIGNED TO A LATER ORIGINAL ROADMAP PHASE | SNT-09 and SNT-10. |
| Full session and replicated infrastructure qualification | EXPLICITLY ASSIGNED TO A LATER ORIGINAL ROADMAP PHASE | SNT-11. Production authority and data rights remain separately gated. |

[Original implementation roadmap](../snt-00/IMPLEMENTATION_ROADMAP.md) ? [Source feasibility and rights](../snt-00/DATA_SOURCE_FEASIBILITY_AND_RIGHTS.md) ? [Original timing budgets](../snt-00/PERFORMANCE_AND_CAPACITY_PLAN.md)
