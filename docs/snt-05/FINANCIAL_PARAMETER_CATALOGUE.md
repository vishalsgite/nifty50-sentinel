# Financial parameter catalogue

The [machine definitions](evidence/definitions.json) give version, formula and unit for every emitted identifier. Its [location map](evidence/catalogue.json) identifies the calculation class and method and the independent oracle subset. Reported facts use the method and accounting dimensions in `FinancialFacts.Code`. The accounting context, applicable scope, source provenance, validity and missingness contract applies to each definition. Conventional ratios require positive qualifying denominators. Unsupported and absent results have typed reasons.

| Original catalogue section | Implementation and remaining evidence |
| --- | --- |
| C · Revenue and segment mix | Raw total, operating, other, and segment revenue. Compatibility-qualified growth variants. Full recurring/geographic/product elimination and segment share reconciliation remain open. |
| C · Profit, EBIT/EBITDA, net income, EPS, NOPAT | Reported and derived results specified in `FinancialMath.profit` and `balance`. Distinct attributable earnings and applicable shares. NOPAT requires annual operating tax. Issuer-specific adjustments, full disclosure tie-outs and comprehensive oracle remain open. |
| C · Assets, liabilities, equity, debt, capital | Reported stocks with accounting reconciliation and qualified bridge; specialized PPE subledgers and preferred/lease classifications require source authority. |
| C · Cash, capex, working capital, efficiency and returns | Cash families, FCF proxy, liquidity, coverage, cycle, ROA/ROE/ROCE/ROIC and related ratios. Actual balance basis and full cash and FX reconciliation are open. |
| C · Growth and acceleration | QoQ, YoY, TTM, signed amount, pp margin changes and compatible acceleration. Adjustment validation for irregular periods and acquisition-led comparability remains open. |
| C · Valuation, dividend and ownership | Multiples, cash and earnings yields, total and float cap, payout and ownership facts. Official share classes, ownership category reconciliations and historical or sector-relative valuation remain open. |
| C · Financial quality | Accruals, release recency and selected revised fact count. Positive CFO streaks, comparable document restatement rate and issuer deadline policy need additional registry and history coverage. |
| C · Sector templates | [Sector applicability](SECTOR_SPECIFIC_FINANCIAL_INTELLIGENCE.md). Several operating and definition-specific fields remain reported-only. |
| D · Earnings, revisions, guidance and dividends | Qualified releases, period changes, reported guidance ranges and dividend fields, retained correction provenance. Consensus, schedule capture, midpoint/delta and standardized surprise require additional evidence. |
| D · Share actions and more complex corporate events | Qualified pure split/reverse/bonus share conversion. New authoritative counts may supersede complex actions; independent terms for rights, buybacks, restructuring, listing changes and structured regulatory/contract events remain open. |

Definitions tagged reported are Class A on admission, derived statement and sector definitions are Class B on changed accounting evidence, and price-sensitive variants are Class C on a compatible qualified price. [Cadence](CALCULATION_ARCHITECTURE_AND_CADENCE.md) · [Acceptance](ACCEPTANCE_MATRIX.md)
