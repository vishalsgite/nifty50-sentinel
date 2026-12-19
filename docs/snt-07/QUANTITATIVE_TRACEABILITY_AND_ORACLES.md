# Quantitative crosswalk

The locally held 29-page specification matched SHA-256 0ad46e829a99b3047ec22158a9066052a430ebac12e95a1f72c7ef934501f2d9. Its [preserved 173-row inventory and eight Sentinel additions](../snt-04r-05r/ORIGINAL_QUANTITATIVE_SPECIFICATION_TRACEABILITY.md) assign Q-26-10 (page 26, section 8.2) and SNT00-06 to SNT-07. The PDF's options sensitivity decompositions are unrelated to equity price-index attribution. All other rows retain the [previous disposition](../snt-06r/evidence/quantitative-crosswalk.json).

| Scope | Implementation | Independent verification |
| --- | --- | --- |
| Q-26-10 breadth and heavyweight factors | BasketMath.distribution | Two-name signed example, missing 60% constituent, 51 prefix masks on four tiers, stable sign, weighted net, HHI, volume and dispersion checks |
| SNT00-06 and PR-02, G5 | BasketMath.evaluate and BasketAssembly | Two-name Q=(4,6), D=10, moves +2 and ?1. Separate all-50 decimal run with unequal quantities, five sectors, factor 0.75, IWF 0.5, divisor 97. Synthetic index levels supplied independently. |
| SNT-00 aligned dependence | Dependence.calculate | Hand cases plus all 3,136 covariance cells, all 3,136 correlation cells, quadratic form, 150 company values, three index and five sector checks in scripts/snt07_oracle.py |
| SNT-00 timing and grid | AnchorPolicy, TechnicalController, CompanyIntelligence, BasketAssembly | AnchorPolicyTest, TechnicalContractTest, CompanyIntelligencePostgresIT and packaged synchronizedCompanyBasket. Missing warmup and unavailable volume remain explicit. |
| PR-04 through PR-07 | BasketStore, CompanySnapshots, BenchmarkStore, CompanyIntelligenceController | Historical inputs, separate clocks, weighted coverage, source correction and typed withdrawal. Financial and GMIE evidence remain separately referenced. |
| PR-08 and PR-09 | Only observed attribution belongs here | Future outcomes, calibration, covariance estimation for predictive distributions and inference remain later phases. |

Run the default Maven suite followed by `python scripts/snt07_oracle.py`. BasketOracleTest exports actual values to ignored target storage. Python independently generates the expected populations using 65-digit Decimal arithmetic. It imports no Sentinel implementation and computes moments using raw cross-products. Limits are 1e-25 for decimal point and weight checks, 1e-18 for covariance, 1e-12 for correlation and 1e-10 squared points for quadratic variance. [Aggregate errors](evidence/oracle.json) preserve the actual result. Run `python scripts/snt05_oracle.py` separately for accounting comparisons. All-50 masks cover each missing count with a declared ordering, not all 2^50 combinations.
