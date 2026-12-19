# Conditional uncertainty

The validation comparison uses provisional residuals from four training sessions following 18 fit sessions. The final models refit on 22 training sessions and use only the eight designated calibration sessions for the empirical law of (return minus location) divided by scale. The last 12 evaluation sessions have no influence on this transformation. No interval widening after evaluation.

| Path | Horizon | 80% covered | Width | 90% covered | Width | Max class ECE |
|---|---|---:|---:|---:|---:|---:|
| Null | M5 | .7855 | .00413 | .8826 | .00539 | .0594 |
| Null | M15 | .7765 | .00687 | .8764 | .00907 | .0460 |
| Momentum | M5 | .8364 | .01104 | .9081 | .01391 | .0429 |
| Momentum | M15 | .8068 | .02180 | .8903 | .02807 | .0284 |
| Reversion | M5 | .7822 | .00296 | .8785 | .00386 | .0741 |
| Reversion | M15 | .7732 | .00429 | .8874 | .00580 | .0505 |

Widths are fractional simple returns. [Strata](evidence/segments.csv) include opening decisions before minute 56, later decisions, each sector, partial and complete profiles, known generator regimes used only for analysis and above versus at-or-below training median realized variance. Missing variance has a separate stratum. Stratum counts refer to scored rows. The full 4,800-obligation denominator is retained per path and horizon. Reliability tables, tail counts, pinball losses and interval confidence bounds appear in the path JSON files.

Several maximum class errors exceed 0.05. Ten fixed bins require 40 observations each. Sparse classes and short correlated samples preclude qualification even where point coverage looks close to nominal. The protocol requires coverage within five percentage points, session intervals containing nominal and no material deterioration by stratum. These gates remain open.
