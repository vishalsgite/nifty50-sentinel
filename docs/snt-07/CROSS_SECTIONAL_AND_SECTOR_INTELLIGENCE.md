# Cross-sectional definitions

All outputs are realized observations. Every name and sector points to the dated listing, sector and reference authority through BasketState. No future target or trade direction is estimated.

| Field | Units and calculation |
| --- | --- |
| change, simple, percent | INR per start share, delta P/P(t), 100 times that fraction. Relative strength subtracts the independent index or covered sector return on the same interval. Sector includes the name. |
| breadth | Up and down use strict positive and negative flat thresholds. Equality belongs to flat. Missing remains separate. Advance/decline is null without declines. Net counts divide by all effective names and conditional net divides by available names. |
| weighted participation | Original floated anchor fractions classified by the same sign. Missing mass remains explicit. Weighted net is up minus down. Divergence subtracts count net from weighted net divided by the group's original weight. |
| weightedSum, conditionalWeightedReturn, equalReturn | sum(wr) on the original denominator, sum(wr) / covered weight, mean of available simple returns. Only a complete basket yields a full weighted return. |
| sampleSd, conditionalWeightedSd | Sample SD with n-1 and covered-weight RMS deviation around the covered weighted mean. Require two valid returns. Range, median and IQR use sorted decimal returns with linear interpolation at (n-1)p. |
| pressure and concentration | Top K by original anchor weight, ties by listing UUID. Show total heavy weight, eligible count, signed and gross sum(wr) and sum(abs(wr)). Weight HHI is sum(w^2) on index fractions. Absolute point HHI is sum(C^2)/sum(abs(C))^2. Largest gross share and point HHI are null at zero gross movement. |
| leadership and ranks | One-based descending return and within-sector ranks. Signed point rank starts at one in each sign by magnitude, zero is unranked. Sector order follows covered weighted return. First and last identify leaders and laggards. These interval ranks are a rotation diagnostic. |
| participation | Positive trailing price movement uses the declared start and end. Eligible interval volume is summed in shares with its own count. Same-slot RVOL above 1 has an independent count and valid denominator. Cumulative RVOL stays in the linked minute feature. Missing exact retail volume remains unknown. |

BasketState.trends counts positive, flat and negative one-minute momentum and SMA distance for each configured technical period. Only a numerical measure from the exact closing minute and qualified endpoint participates. Each distribution has separate available mass and count. A period with zero available names is unavailable. The sign of SMA distance indicates above or below that average. Exact equality is flat. No missing measure contributes a fabricated zero.

No aggregation of sentiment, hidden orders, aggressor flow or inferred institutional participation. Prior-window rank changes, estimated factor exposures and trained PCA require separately qualified populations. No unqualified scores are substituted.
