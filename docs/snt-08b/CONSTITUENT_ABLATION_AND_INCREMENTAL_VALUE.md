# Incremental constituent value on invented paths

G1 uses independent index history and intraday time only. Each other group adds one family to that same history. G2 adds 50 company returns, G3 adds effective-weight breadth and 50 signed contributions, G4 adds sector returns, sector breadth and sample dispersion, G5 adds concentration and dependence, and G6 adds 50 lagged Java RSI measurements. These are statistical comparisons of information sets. Sector and company features enter the independent index problem. Individual company models only use own history, own technical context and independent index history, avoiding self-inclusion in sector benchmarks.

G7 and G8 have explicit financial and GMIE column contracts and return NO_MATCHED_ENRICHMENT_EDITION. The original arithmetic population cannot provide compatible issuer histories or event intelligence for the new dates and paths. Neither is scored. A populated fixture field does not establish incremental value.

## Co-primary ablations

Relative Brier change in percent versus G1 on the same 63 index decisions, including masked optional inputs. Positive is better. Each group is an independently registered addition. The complete-context slice contains 55 decisions and its paired Brier scores are in [the ablation file](evidence/ablation.csv).

| Scenario | Horizon | Returns G2 | Weighted G3 | Sectors G4 | Dependence G5 | RSI G6 |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| null | M5 | -6.84 | -6.73 | +0.58 | -2.03 | -6.21 |
| null | M15 | -9.76 | -7.87 | -6.08 | -0.47 | -4.87 |
| momentum | M5 | -0.50 | -0.49 | +1.90 | +0.26 | +3.48 |
| momentum | M15 | +1.81 | +1.32 | +3.89 | -0.39 | +0.91 |
| reversion | M5 | +3.86 | +3.76 | -3.52 | +0.64 | -6.74 |
| reversion | M15 | +3.28 | +3.40 | -1.40 | -0.96 | +0.90 |

The sector addition on the momentum path improved M15 Brier by 3.89%. Its one-sided 95% lower bound on absolute loss advantage was -0.00874. The reversion path M15 challenger lost 15.97% relative to its frozen reference. That reference used unconditional smoothed class probabilities. Directional signs were recovered in development by the one-minute index AR fits with slopes -0.0670, +0.5846 and -0.6481 respectively on 125 rows each. The null control still admits chance apparent gains. No selected primary comparison established a positive paired lower bound. No variant was reselected after evaluation.

## All horizons

Candidate MAE in native units, Brier and relative Brier skill in percent against the development-selected benchmark. Each row covers 63 of 64 index forecasts and 3,199 of 3,200 company forecasts across eight sessions per scenario. The company result pools individually fitted models and references. M5 and M15 are co-primary. Remaining rows are exploratory. [Full numerical comparison](evidence/comparison.csv) and [confidence intervals](evidence/uncertainty.csv).

| Path | Horizon | Index MAE | Brier | Skill % | Company MAE | Brier | Skill % |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| null | M1 | 10.1121 | 0.58583 | +0.36 | 0.2101 | 0.62103 | -2.93 |
| null | M3 | 19.3403 | 0.65702 | -11.25 | 0.3663 | 0.58184 | -3.21 |
| null | M5 | 21.5680 | 0.62987 | +0.58 | 0.4233 | 0.56970 | -2.93 |
| null | M10 | 27.6177 | 0.55362 | -6.42 | 0.6338 | 0.56539 | -4.11 |
| null | M15 | 34.2852 | 0.56654 | -0.07 | 0.7169 | 0.55340 | -2.53 |
| null | M25 | 41.9614 | 0.49945 | +3.64 | 0.9138 | 0.54407 | -1.51 |
| null | M30 | 47.1873 | 0.61537 | +0.07 | 0.9546 | 0.54312 | -1.38 |
| null | M60 | 63.9836 | 0.72471 | -25.62 | 1.3442 | 0.54678 | -1.09 |
| null | REMAINING_SESSION | 68.9740 | 0.57689 | +0.69 | 1.6792 | 0.53976 | +0.56 |
| momentum | M1 | 9.5740 | 0.47040 | -0.72 | 0.1910 | 0.48555 | +4.19 |
| momentum | M3 | 28.1006 | 0.45902 | -4.38 | 0.5645 | 0.46206 | +5.35 |
| momentum | M5 | 39.6414 | 0.47458 | +0.26 | 0.8770 | 0.49594 | +2.03 |
| momentum | M10 | 60.2109 | 0.48679 | +0.95 | 1.3588 | 0.52464 | -0.26 |
| momentum | M15 | 78.7012 | 0.50439 | +3.89 | 1.7935 | 0.52059 | +0.32 |
| momentum | M25 | 109.5609 | 0.49492 | -5.30 | 2.3455 | 0.52552 | -0.53 |
| momentum | M30 | 130.5141 | 0.50072 | -0.50 | 2.6760 | 0.53100 | -1.38 |
| momentum | M60 | 181.4208 | 0.53551 | -5.02 | 3.8840 | 0.54424 | -4.00 |
| momentum | REMAINING_SESSION | 194.5019 | 0.55284 | -4.18 | 5.0380 | 0.53663 | +0.86 |
| reversion | M1 | 11.0525 | 0.44947 | -3.46 | 0.2259 | 0.46772 | +4.15 |
| reversion | M3 | 13.7058 | 0.53698 | +0.92 | 0.2864 | 0.49199 | +4.98 |
| reversion | M5 | 16.5387 | 0.52338 | +0.64 | 0.3444 | 0.52389 | +2.55 |
| reversion | M10 | 21.9343 | 0.57604 | -6.20 | 0.4379 | 0.54858 | -2.03 |
| reversion | M15 | 26.6022 | 0.60443 | -15.97 | 0.5069 | 0.54114 | -0.78 |
| reversion | M25 | 35.6311 | 0.56955 | -1.06 | 0.6097 | 0.53641 | -0.86 |
| reversion | M30 | 37.1860 | 0.58034 | +6.44 | 0.6386 | 0.53853 | -2.05 |
| reversion | M60 | 48.9272 | 0.66867 | -14.73 | 0.8924 | 0.53275 | -0.56 |
| reversion | REMAINING_SESSION | 81.3553 | 0.67134 | -21.30 | 1.1966 | 0.55321 | -2.03 |
