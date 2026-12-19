# Observed interval mathematics

BasketMath.evaluate consumes the entire effective membership with nullable observations. Production inputs are disabled. The pure kernel accepts explicitly qualified decimal INR prices, shares, IWF, methodology factor, point divisor and an independently supplied price-index pair. BasketAssembly resolves its own authority from the synthetic Sentinel edition and V18. A client cannot post weights or an index level to the basket endpoint.

| Basis | Computation | Conditions |
| --- | --- | --- |
| A | Q = shares times IWF times factor. M = sum(QP). Levels M/D, weights QP(t)/M(t), points Q times delta P/D. | Positive divisor and complete quantities. Installed synthetic cash uses verified adjusted shares and unit factor. Missing start prices withhold floated weights and levels. Other qualified points can still be partial. |
| B | Iobs(t) times w(t) times simple return | Complete authoritative decimal vector summing to one. For a prior reference, project all weights by P(t)/P(reference) then divide by their complete sum. Incomplete projection withholds the vector. The synthetic adapter uses complete shares evidence without a divisor. |
| C | Same point scale using dated lagged fractions | Complete rounded publication with known precision, price basis, dated authority and exact fraction closure. Research proxy with stricter closure than import. No redistribution of a rounding residual. |
| D | Only unweighted diagnostics | Missing, stale, incomplete or incompatible weight inputs. Original qualified reference coverage is a separate quantity. |

Market values are supplied in paise and converted exactly to INR. Positive points lift the price index. Decimal128 division with exact sums and products preserves signed attribution. At full coverage the A identity check uses max(1e-8 points, 1e-10 times absolute point sum). Sector totals must agree exactly. e = observed minus reconstructed. Interval residual = observed change minus point sum. Only A has independent levels. An unavailable index never becomes a reconstructed observation. Missing endpoints suppress full residuals. The historical point total can be partial.

Simple split and bonus scenarios require a supplied shares-per-old-share ratio and unchanged divisor. The kernel expresses the endpoint in start-share units. Ordinary dividends use raw price change with no reinvestment. Special dividend, rebalance, halt, session and divisor crossings have no automatic continuity. The application rejects unresolved actions and crossings, including dividends where the edition cannot distinguish special treatment. No live publisher rules are inferred. G5 still needs 20 or more entitled paired sessions and separately approved approximation tracking.
