# Complete formula oracle coverage

The technical registry has 131 executable definitions. This evidence maps each key to its actual checked population. **131** distinct registry keys have an identified independent Decimal, packaged-expected-value or fixed hand-derived numeric assertion in the named tests. The coverage is at the named definition level. Some definitions have a single hand-derived fixture and still lack broader negative, source-lineage and end-to-end authority cases. This crosswalk excludes tied cross-sectional rank from the registry count, because it is a separate primitive.

| Population | Result |
| --- | --- |
| Daily | 105 windows and 69 distinct keys, 18,120 numeric comparisons and 45 null checks. Max absolute error 1.028865881380625e-11. Existing mixed absolute/relative tolerances and incremental equivalence preserved. |
| Intraday | 12 windows across 1m/5m/15m and 27 keys, 324 comparisons. Max absolute error 1.8189894035458565e-12. |
| Synchronized ratios | Three independent Decimal values and four explicit withholding checks. Max absolute error 4.440892098500626e-16. |
| Packaged books | Nine independently expected keys, 450 checked numeric/unit/disposition instances across all 50. |
| Financial | 258 registered definitions. 149 independently scored against the current Decimal all-50 regular INR corpus, with 5,027 numeric and 2,423 withholding cases. The separate `FinancialSectorOracleTest` checks 27 more derived definitions using hand-derived positive cases and selected withholding boundaries. This gives 176 of 258 definitions with independent comparison evidence. Those definitions are 122 derived and 54 reported. Another 79 reported definitions and the three durable financial comparison outputs still lack equivalent definition-level coverage. The earlier 110-definition evidence is retained. |

The fixture qualification covers definition identity, units and metadata in the prior scopes and selected new cases. Broad positive/negative case coverage or exclusive cut and lineage evidence per every registered definition remains incomplete. A reported-data key and a withholding assertion have separate labels in the machine inventory.

[Machine coverage crosswalk](evidence/formula-coverage.json) ? [Technical/financial calculation ledger](../snt-04r-05r/COMPLETE_CALCULATION_COVERAGE_LEDGER.md) ? [Current financial oracle](evidence/financial-oracle.json) / [Retained 110-definition oracle](../snt-04r-05r/evidence/financial-oracle.json)

The [C.1 financial evidence inventory](../snt-04r-05r-c.1/evidence/financial-definition-disposition.json) adds typed tests for the remaining 79 reported facts and separately classifies the three operational comparisons.
