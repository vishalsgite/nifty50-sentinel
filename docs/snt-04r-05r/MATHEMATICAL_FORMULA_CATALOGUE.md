# Mathematical formula catalogue

The executable entries below extend the [page-level inventory](ORIGINAL_QUANTITATIVE_SPECIFICATION_TRACEABILITY.md). The evidence labels link to [independent verification](FORMULA_LEVEL_ORACLE_VERIFICATION.md). Cash prices are INR per share. A completed candle must be in the same listing, declared price basis and qualified calendar grid, with its durable availability strictly earlier than the calculation knowledge cut. Missing bars break adjacency. Sessions with an unresolved action or incompatible basis are withheld. Each source's provenance stays separate.

## Cash snapshot calculations

**Input and cadence.** From the witnessed Sentinel-owned FULL cash observation, use best bid B, ask A, displayed quantities Qb and Qa, level counts and order counts from the same observation. The automatic path attaches the snapshot to a completed live one-minute cut by listing, security and reference edition, with an independent source-age and book-quality disposition. The operator read has the same arithmetic. The upper bound of an exchange time encoded to seconds must precede the market cutoff. The fixture default maximum quote age is five seconds, configurable through the existing book settings. Missing/expired authority, an auction, a crossed or locked book, bad levels, incomplete depth, stale quote, invalid clocks and invalid denominators have distinct eligibility rules. Book quality diagnosis can be available when prices are withheld.

| Reference | Formula and unit | Executable method and verification |
| --- | --- | --- |
| B01 | Valid displayed bid/ask counts in levels. Sum visible accepted levels as two quantities in shares and two order counts in orders. Positive strictly ordered quotes precede a padded suffix. | `Microstructure.inspect / side`. Invalid or overflowing side evidence withholds associated values. Book Depth tests and all-50 book fixture. |
| B02 | Same-snapshot B and A, INR/share, valid two-sided book. | `Microstructure.inspect`. Book and ledger fixtures. |
| B03 | Midpoint M=(B+A)/2, INR/share. | `Microstructure.inspect`. Hand-derived midpoint and FULL fixture. |
| B04 | Quote age = cut minus source-second upper bound. Last trade age uses separate field and bounds. Trading distance withholds stale, missing or invalid trade evidence. | `Microstructure.inspect`. Independent stale-trade/fresh-quote hand case and strict boundary regressions. |
| B05 | Spread A−B in INR/share, (A−B)/M as fraction, 10,000(A−B)/M in bps. | `Microstructure.inspect`. Hand cases and all-50 spread check. |
| B06 | Weighted midpoint U=(B Qa+A Qb)/(Qb+Qa), INR/share. | `Microstructure.inspect`. Hand checks with unequal and extreme equal quantities; stable bounded arithmetic. |
| B07 | First-level (Qb−Qa)/(Qb+Qa), fraction. | `Microstructure.imbalance`. Exact hand check, book fixture. |
| B08 | Same formula over the sum of exactly five validated levels per side. Reported aggregate quantity imbalance is a separate proxy. | `Microstructure.inspect / imbalance`. Same packet full-depth fixture and shallow withholding case. |
| B09 | FULL cash is 184 bytes with ten 12-byte depth rows. Last-price, cumulative count, last-trade and quote timestamps have separate wire fields. | `KiteCashDecoder`, Sentinel market intake and SQL/Kafka fixtures. |
| B10 | Valid order needs bid strictly below ask and coherent positive levels. Withhold on locked, crossed, zero-sided, malformed or expired input. | `Microstructure.inspect / side`. Locked baseline failure, repaired test and retained crossed/stale assertions. |
| B11 | Worked p.25 midpoint from quoted inputs is 186.90 INR/unit. Weighted midpoint also needs both quantities. | `Microstructure.inspect`. Same formula applies to cash. The worked derivative packet belongs to S1/QFAE. |
| B12 | U−M in INR/share and (U−M)/M as fraction. | `Microstructure.inspect`. All-50 hand-derived unnormalized result, extreme-depth symmetry and quote guards. |
| B13 | Quoted spread and depth measurements are observable. Realized aggressor flow needs trade-side evidence. | `Microstructure.inspect`. No aggressor feature. |
| B14 | Qualified snapshot counter delta Vt−Vprior in shares. Same stream, successive frames, compatible listing/calendar, monotone counter and retained prior witness required. | `Microstructure.delta`. Exact volume in snapshot-derived bars still requires qualified boundary evidence. |
| B15 | Provider ATP and (qualified LTP/ATP)−1. Candle approximation sum(typical price × interval volume)/sum(volume), current-price distance separately. | `Microstructure.inspect` and `TechnicalEngine.State.session`. Price/volume proxies and stale trade cases. |
| B16 | Momentum C/Cprev−1, same-slot RVOL current cumulative or interval volume over a matching past-session median. SMA average, SMA-seeded EMA, Wilder RSI/DM/DI/ADX/ATR and Bollinger population SD. | `TechnicalEngine.State.accept/result/session/median`. Decimal and retained historical fixture suite. Qualified cash prices only, all eligible grids; distinct bounds and no candidate trade rules. |

## Volatility

Sample variance means the sum of squared deviations from the mean divided by n−1; population variance uses n. A daily close-to-close sample uses n adjacent returns and therefore n+1 qualified bars. n consecutive daily full sessions allow open-to-close and range terms; overnight terms also require the close preceding the first session. Intraday rolling results use adjacent returns within one continuous grid segment. The complete-session estimator uses first-open-to-first-close plus subsequent close-to-close returns. For observed snapshot candles this is an observable opening-price proxy on that candle basis. A grid with a partial tail, missing slot or discontinuity cannot qualify as a complete session. There is no annualized field.

| Reference | Equation and unit | Executable method and evidence |
| --- | --- | --- |
| V01 | sqrt(sample variance of ln(Cj/Cj−1)), log-return per sampling period. | `TechnicalEngine.State.volatility`. Decimal daily and intraday comparisons. |
| V02 | Mean of ln(H/L)²/(4 ln 2), period variance; square root for volatility. | `TechnicalEngine.State.accept/volatility`. Decimal daily score. |
| V03 | Mean of 0.5 ln(H/L)²−(2 ln 2−1) ln(C/O)², period variance; square root for volatility. | Same path. Decimal daily score. Negligible numerical residue has a separate branch from invalid negative results. |
| V04 | Mean of ln(H/O)ln(H/C)+ln(L/O)ln(L/C), period variance; square root for volatility. | Same path. Decimal daily score. |
| V05 | Sample variance of ln(Oj/Cj−1), log-return²/session. | `TechnicalEngine.State.gapVolatility`. Daily Decimal windows and predecessor withholding. |
| V06 | Sample variance of ln(C/O), log-return²/session. | Same path, distinct output, n daily sessions. |
| V07 | Var(overnight)+k Var(open→close)+(1−k)mean(RS), k=.34/(1.34+(n+1)/(n−1)); variance then sqrt. | Same path. Two component denominators n−1 and RS mean denominator n. |
| V08 | Daily windows 5, 10, 20, 30 and 60, validated `sentinel.technical.daily-volatility`. | `TechnicalSettings.windows`, `TechnicalEngine.State.distribution` and `TechnicalController.bounded`. Automatic daily initialization defaults to 120 calendar days, set by `sentinel.calculations.daily-history-days` up to 366, with eligible available data determining warmup. |
| V09/V14 | Proposed annual variance = period variance × a qualified like-period count per year; volatility = sqrt(annual variance). Intraday full-session RV scaling requires comparable regular sessions. | Missing authorized annualization policy and qualified evidence. No fixed 252 or intraday scaling applied. |
| V10/V11 | Rolling sum of n squared intraday log returns and square root, separate units per window. | `TechnicalEngine.State.distribution`. Decimal check for 1m, 5m and 15m. |
| V12/V13 | Complete-session sum of squared log returns and square root, separate units per session. | `TechnicalEngine.Session.add` and `State.session`. Decimal checks for all three grids and incomplete-session tests. |
| V15 | Qualified CTS alignment and count. Partial-tail intervals invalidate full-session coverage; calendar supplies session boundaries. | `TechnicalAssembly.axis`. Remaining special-session, action and authority faults tracked in the acceptance matrix. |
| V16 | Synchronized RV ratios RV(grid A, start, end)/RV(grid B, start, end) with consistent anchor and positive denominator. | Missing synchronized runtime join and independent coverage. Separate raw estimators do not establish this ratio. |
| V17 | Population and sample adjacent log return variances, log-return² per sampling period. | `TechnicalEngine.State.volatility`. Both denominators independently tested on all grids. |

## Independent Sentinel scope supplement

| Ref | Definition, owner and evidence |
| --- | --- |
| C01 | Sentinel SNT-05 owns typed reported/derived facts, compatible fiscal periods, company and sector ratios and accounted financial events. `FinancialPeriods.asOf`, `FinancialMath.prepare/evaluate`, `SectorMath.derive`. Quarterly to annual/restated knowledge evidence and sector details remain in the [SNT-05 calculation ledger](COMPLETE_CALCULATION_COVERAGE_LEDGER.md). |
| C02 | Current equity cap uses qualified price × contemporaneous ordinary shares. Free-float cap uses contemporaneous qualified float evidence. `ValuationMath.capital`. Separate launch gates for source authority, share basis and unsupported corporate-action profiles. |
| C03 | SNT-07 owns effective weights Q_i P_i/ΣQ_j P_j, indexed points Q_iΔP_i/divisor, aggregated points, advance/decline, weight-based breadth, concentration and dispersion. Use a synchronized cohort and show missing weight; independent authoritative weight/divisor/open-close contracts are required. |
| C04 | SNT-06 candidate use of GMIE events and Sentinel exposure, with release, knowledge, disclosure and rights evidence. Open pending predecessor exit. |
| C05 | SNT-04 `RelativeMath.measured/rank` has independently derived paired beta, covariance, correlation, residual and tied ranks. Matched executable cut building and effective cohort qualification remain partial. |
| C06 | Feature Engineering and Prediction Engine own aligned past-only fitting, leakage control, dependence-aware joint distributions, uncertainty scores and empirical qualification. |

[Technical source](../../src/main/java/com/zerored/sentinel/technical) · [Financial source](../../src/main/java/com/zerored/sentinel/financial) · [Technical catalogue](../snt-04/TECHNICAL_PARAMETER_CATALOGUE.md) · [SNT-00 financial catalogue](../snt-00/FINANCIAL_PARAMETER_CATALOGUE.md)

## Closure additions

`Annualization`, `TechnicalEngine.State.dailyEligibility/annual` and `SessionVarianceRatios.calculate` supply the scoped V09/V14/V16 functions. Historical statements in this catalogue retain their addendum-era scope. Current evidence and remaining runtime qualification are in the [closure mathematical report](../snt-04r-05r-c/MATHEMATICAL_CLOSURE.md).
