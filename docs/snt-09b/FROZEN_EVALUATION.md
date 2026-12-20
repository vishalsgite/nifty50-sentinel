# Frozen index evaluation

M5 and M15 are co-primary. Each row below uses 176 identical decisions. Skill is 100 times one minus Brier divided by the validation-selected index reference loss. Positive means lower loss. Lower is the first Holm one-sided 2.5% bound in absolute Brier units on the selected model's paired gain.

| Path | Target | Direct | Bottom-up skill | Hybrid skill | Frozen selection | Lower |
|---|---|---|---:|---:|---|---:|
| Exact | M5 | zero | +3.131% | +2.850% | hybrid | .00598 |
| Exact | M15 | zero | +5.471% | +3.322% | zero | 0 |
| Tracking | M5 | zero | -2.197% | +.548% | zero | 0 |
| Tracking | M15 | ridge | -3.604% | -.446% | hybrid | -.00714 |
| Null | M5 | ridge | -4.874% | -.860% | hybrid | -.00838 |
| Null | M15 | ridge | +2.717% | +2.477% | bottom-up | -.00207 |

Only the exact-control M5 selection clears the proposed relative floor and first lower-bound check. Its maximum class ECE is .0844, above .05. Only 19 neutral outcomes exist on that cut population. The exact M15 bottom-up result did not earn selection. The separate-index M15 hybrid lost on Brier, point MAE and WIS against their respective frozen references. The null M15 apparent gain has a negative lower bound. No promotion or market evidence follows.

[Comparison table](evidence/comparison.csv) contains all 270 path-horizon-model rows. [Exact](evidence/exact.json), [tracking](evidence/tracking.json) and [null](evidence/null.json) include reliability bins, confusion, tails, median-point MAE, RMSE, return WIS and widths, classification, relative gains, regime and sector losses. The three-component loss vectors are Brier, point MAE and return WIS. Brier uses the sum across classes. Log loss uses the preserved SNT-08B score-only safeguard. Quantile scores use pinball loss. Argmax uses first maximum, historical balanced accuracy uses the original tie rule and unsupported classes stay undefined. The tracking M5 selected control issued zero confident directions. Conditional recommendation accuracy there is undefined.

Uncertainty uses the previous stationary circular session bootstrap, seed 808, 10,000 draws, mean block length five sessions with one and ten as sensitivities. The main candidate, product diagnostic and direct probability reference retain paired intervals against the appropriate reference by metric. Apply the Holm first threshold across the two primary claims within each experiment. The second claim also fails on the exact path. Other horizons remain exploratory. The [gate diagnostics](evidence/gates.json) preserve magnitude, interval, calibration, sparsity, sample and timing gates. There are zero genuine eligible research sessions.
