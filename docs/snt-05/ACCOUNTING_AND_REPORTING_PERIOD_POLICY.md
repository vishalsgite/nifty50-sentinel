# Accounting and reporting periods

`FinancialFacts.Period` stores fiscal-year start, inclusive period start and exclusive period end. Three-month quarters may begin in any month. Shortened, changed and irregular fiscal periods lack an authoritative compatibility model and are unqualified. Statements are selected under one issuer, reporting entity, regime, taxonomy, scope, currency and definition basis.

| Period | Policy |
| --- | --- |
| Discrete quarter | Prefer an explicitly reported quarter. For compatible flows, subtract the previous cumulative period from the current cumulative period. Q1 uses its own cumulative value. |
| Half / year / fiscal year to date | Prefer the matching reported cumulative period. Use contiguous quarter aggregation when the field supports it. H2 can be built from Q3 and Q4. |
| TTM | Four non-overlapping, compatible, contiguous quarters. A missing flow withholds only the dependent output. |
| Stocks | Carry the closing balance for the selected interval when available. Financial conditions such as working capital use compatible balances for the defined date. |
| Weighted-average shares | Weight compatible discrete quarter share counts by covered days. Never de-accumulate EPS, ratios or share averages. |
| Per-share dividends | Sum qualified discrete DPS on a common basis. Dynamic yield is withheld if intervening actions make that basis ambiguous. |
| Accounting reconciliation | Compare reported assets to liabilities and equity using the sum of the three half-last-reported-unit bounds. Keep original reported values. |

`FinancialOutput.growth` requires compatible definitions, physical units, share bases, duration and a strictly positive baseline. Absolute changes and percentage-point shifts have their own units. Reported-rate output preserves the issuer convention. Prices, consolidated earnings and ownership claims have separate provenance. [Financial mathematics](FUNDAMENTAL_FINANCIAL_MATHEMATICS.md)
