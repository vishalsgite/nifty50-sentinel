# Dependence

Dependence.calculate takes a bounded contiguous panel of decimal-fraction simple returns, a fixed basis string, original point exposures and an exact listing-to-sector map. Axis order is sorted listing UUID, independent NIFTY and sorted sector IDs. Each sector return uses that sector's fixed exposure denominator. The application builds a trailing one-minute window only for complete A intervals, a single calendar segment and a common effective authority. Missing observations stop the contiguous suffix. An insufficient suffix withholds the matrix.

Covariance uses centered compensated dot products divided by T-1. Correlation divides by the product of sample SDs. Zero variance leaves correlation absent. Only defined company pairs enter the off-diagonal mean. A pivoted symmetric Schur complement checks positive semidefiniteness with tolerance 1e-12 times the largest diagonal. Singular matrices can pass. No inversion or fitted shrinkage is claimed.

For point exposure a = QP(t)/D, variance is a^T Sigma a in squared index points. The implementation evaluates the equivalent squared norm of the centered return matrix times a divided by T-1. The Decimal oracle directly evaluates the quadratic form across 2,500 company pairs. Index and sector columns are diagnostic. No predictive residual variance, marginal probability aggregation, quantile addition or distribution fitting is included.

Hand cases include common shocks, exact cancellation, rank deficiency, constant returns and a rejected indefinite matrix. The independent rolling panel uses 60 of 64 aligned observations, 50 listings, five sectors and one benchmark. See [numerical evidence](evidence/oracle.json).
