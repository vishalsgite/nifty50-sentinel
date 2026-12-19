# Folds and purging

[folds.py](../../research/folds.py) orders qualified session opens. Every listing, shared sector, event context and index row from one UTC decision inherits one session group. Validate eligibility within the group. The interval [t,u] is closed for purging. An endpoint equal to or beyond the next block start is purged, including a long remaining-session interval. A maturity equal to or later than the applicable freeze is excluded. A feature known at or after t is rejected.

| Final fixture fold, one-based sessions | Expanding | Rolling |
| --- | --- | --- |
| Training | 1 through 6 | 3 through 6 |
| Validation | 8 and 9 | 8 and 9 |
| Calibration | 11 | 11 |
| Final evaluation | 13 and 14 | 13 and 14 |

Sessions 7, 10 and 12 provide full-session gaps. Earlier folds end training after sessions 4 and 5. Final sessions stay locked. A real research registration must size these windows before any outcome inspection. Synthetic holdout changes are adversarial tests only.

Fit separately for each horizon and company or index scope. Only eligible training keys enter preprocessing. Ignore empty and constant fields, clip using training order statistics at offsets floor(n/100) from each end and store clipped mean and population standard deviation. Missing values receive the training mean only in the transform with a separate mask. Raw evidence remains missing. Training key and value hashes pin provenance. Seasonal fitting, PCA and calibration remain disabled. The fixture does no predictive fitting.
