# Final synthetic comparison

The classifier, reference identities, parameters and conditional residuals were frozen before final issuance. Every horizon and path paired 4,797 eligible observations at 96 decision times. Each path contributes 12 session groups. The evaluation block is now spent.

| Path | Target | Selected | Brier / MAE / WIS reference | Relative Brier | Lower gain | INR MAE gain | WIS gain | Worse names |
|---|---|---|---|---:|---:|---:|---:|---:|
| Null | M5 | pooled | linear / EW / EW | +1.929% | -.00531 | .007717 | .0000404 | 17 |
| Null | M15 | pooled | linear / EW / zero | +1.176% | -.00398 | -.000812 | .0000470 | 18 |
| Momentum | M5 | pooled | AR / AR / AR | +.305% | -.00682 | -.000221 | .0000311 | 24 |
| Momentum | M15 | pooled | AR / AR / AR | -.402% | -.01794 | -.013539 | .0000333 | 28 |
| Reversion | M5 | sector | AR / AR / AR | +.168% | -.00831 | -.000539 | .0000115 | 23 |
| Reversion | M15 | pooled | AR / AR / AR | +.080% | -.00788 | .000837 | .0000238 | 29 |

Gain is reference minus selected loss. Worse names count negative paired Brier gain out of 50. Momentum M5 gained in the finance sector but lost in industry and technology. Reversion M5 lost in finance. None reached the proposed 2% primary probability floor. The lower bound uses the first Holm threshold of 2.5% one-sided across M5 and M15 within a path. Neither primary clears that first step on any path. No confirmatory secondary claims.

The paired stationary circular bootstrap uses 10,000 draws, seed 808, expected block length five sessions and sensitivity lengths one and ten. Entire contemporaneous groups move together. The three path JSON reports include paired intervals and the upper one-sided relative MAE deterioration, calibration and all historical score conventions. [Verification](evidence/verification.json) includes session mean and median improvement and class counts. Equal-company scores average each name's loss. Original-weight losses sum the fixed starting fraction times loss per eligible name divided by 96 cuts, with mean mass 0.9990625. Missing mass is unallocated.

At exploratory M1, momentum persistence achieved synthetic Brier .3679 versus .5742 for the unconditional control. Reversion pooled achieved .4159 versus .5767. On null the selected pooled fit deteriorated to .6028 from .5990. The null primary apparent gains against validation-selected references have negative lower bounds. Those results demonstrate why short synthetic comparisons cannot certify improvement.

[All nine horizons and models](evidence/models.csv), [1,350 company summaries](evidence/companies.csv), [segments](evidence/segments.csv) and detailed [null](evidence/null.json), [momentum](evidence/momentum.json) and [reversion](evidence/reversion.json) reports retain successes and losses. Scored eligibility is distinct from live on-time coverage. No such live timing measurement exists.
