# Technical parameter catalogue

The remediation uses registry version SNT04-2. The opening range measures continuous-session minutes and persisted variants bind source and warmup. [Current coverage](../snt-04r-05r/COMPLETE_CALCULATION_COVERAGE_LEDGER.md)

The original registry version was SNT04-1. Rolling bars require qualified compatible intervals, a contiguous path, positive OHLC and the required warmup. Snapshot metrics require a current committed cash observation and valid book when used. Paired estimates use only synchronized past eligible returns. Each output supplies either a finite value or a reason. Units labelled period are unannualized. [Implementation](../../src/main/java/com/zerored/sentinel/technical/TechnicalMetric.java) · [Independent references](FINANCIAL_MATHEMATICS.md)

| Key | Formula or source | Unit | Type | Calculation |
| --- | --- | --- | --- | --- |
| `price_change` | C-Cprev | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `simple_return` | C/Cprev-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `percent_change` | 100*(C/Cprev-1) | percent | DERIVED | `TechnicalEngine.State.result` |
| `log_return` | ln(C/Cprev) | log-return | DERIVED | `TechnicalEngine.State.result` |
| `momentum` | C/C[n]-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `cumulative_return` | expm1(sum of n adjacent log returns) | fraction | DERIVED | `TechnicalEngine.State.result` |
| `open_return` | C/O_session-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `prior_close_return` | C/compatible prior session C-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `range` | H_session-L_session | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `normalized_range` | (H_session-L_session)/C | fraction | DERIVED | `TechnicalEngine.State.result` |
| `range_position` | (C-L_session)/(H_session-L_session) | fraction | DERIVED | `TechnicalEngine.State.result` |
| `previous_high` | completed prior session high | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `previous_low` | completed prior session low | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `previous_close` | completed prior session close on declared source basis | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `opening_gap` | session open / compatible prior source close - 1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `prior_low` | minimum L of n prior completed bars | INR/share | PROXY | `TechnicalEngine.State.result` |
| `prior_high` | maximum H of n prior completed bars | INR/share | PROXY | `TechnicalEngine.State.result` |
| `distance_prior_low` | C/prior rolling low-1 | fraction | PROXY | `TechnicalEngine.State.result` |
| `distance_prior_high` | C/prior rolling high-1 | fraction | PROXY | `TechnicalEngine.State.result` |
| `opening_high` | max H over first n complete session slots | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `opening_low` | min L over first n complete session slots | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `opening_break_up` | C/opening high-1 after opening range | fraction | DERIVED | `TechnicalEngine.State.result` |
| `opening_break_down` | C/opening low-1 after opening range | fraction | DERIVED | `TechnicalEngine.State.result` |
| `sma` | mean of n closes | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `sma_distance` | C/SMA-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `ema` | SMA seed then alpha=2/(n+1) recursive mean | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `ema_distance` | C/EMA-1 | fraction | DERIVED | `TechnicalEngine.State.result` |
| `macd` | fast EMA minus slow EMA | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `macd_signal` | EMA seeded from valid MACD values | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `macd_histogram` | MACD minus signal | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `macd_normalized` | MACD/C | fraction | DERIVED | `TechnicalEngine.State.result` |
| `macd_histogram_normalized` | (MACD-signal)/C | fraction | DERIVED | `TechnicalEngine.State.result` |
| `rsi` | 100*Wilder(gain)/(Wilder(gain)+Wilder(loss)); flat 50 | index-0-100 | DERIVED | `TechnicalEngine.State.result` |
| `true_range` | max(H-L,abs(H-Cprev),abs(L-Cprev)) | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `atr` | Wilder mean of true ranges | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `atr_normalized` | ATR/C | fraction | DERIVED | `TechnicalEngine.State.result` |
| `plus_dm` | H-Hprev if greater than Lprev-L and positive | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `minus_dm` | Lprev-L if greater than H-Hprev and positive | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `plus_di` | 100*Wilder(+DM)/Wilder(TR); flat 0 | index-0-100 | DERIVED | `TechnicalEngine.State.result` |
| `minus_di` | 100*Wilder(-DM)/Wilder(TR); flat 0 | index-0-100 | DERIVED | `TechnicalEngine.State.result` |
| `dx` | 100*abs(+DI-(-DI))/(+DI+(-DI)); flat 0 | index-0-100 | DERIVED | `TechnicalEngine.State.result` |
| `adx` | Wilder mean seeded from valid DX | index-0-100 | DERIVED | `TechnicalEngine.State.result` |
| `rolling_mean` | mean of n closes | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `price_pop_variance` | M2/n of n closes | (INR/share)^2 | DERIVED | `TechnicalEngine.State.result` |
| `price_sample_variance` | M2/(n-1) of n closes | (INR/share)^2 | DERIVED | `TechnicalEngine.State.result` |
| `price_sd` | sqrt(M2/n) | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `bollinger_upper` | mean+2 population SD | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `bollinger_lower` | mean-2 population SD | INR/share | DERIVED | `TechnicalEngine.State.result` |
| `bollinger_width` | 4 population SD/mean | fraction | DERIVED | `TechnicalEngine.State.result` |
| `price_z_score` | (C-mean)/population SD | z-score | DERIVED | `TechnicalEngine.State.result` |
| `realized_variance` | sum n squared adjacent intraday log returns | log-return^2/window | DERIVED | `TechnicalEngine.State.result` |
| `realized_volatility` | sqrt(intraday realized variance) | log-return/specified-window | DERIVED | `TechnicalEngine.State.result` |
| `sample_return_volatility` | sqrt(sample variance of n log returns) | log-return/sampling-period | DERIVED | `TechnicalEngine.State.result` |
| `parkinson_variance` | mean of log(H/L)^2/(4 ln 2) | log-return^2/period | DERIVED | `TechnicalEngine.State.result` |
| `parkinson_volatility` | sqrt(period Parkinson variance) | log-return/period | DERIVED | `TechnicalEngine.State.result` |
| `garman_klass_variance` | mean of 0.5 log(H/L)^2-(2 ln2-1)log(C/O)^2 | log-return^2/period | DERIVED | `TechnicalEngine.State.result` |
| `garman_klass_volatility` | sqrt(period Garman-Klass variance) | log-return/period | DERIVED | `TechnicalEngine.State.result` |
| `rogers_satchell_variance` | mean of log(H/O)log(H/C)+log(L/O)log(L/C) | log-return^2/period | DERIVED | `TechnicalEngine.State.result` |
| `rogers_satchell_volatility` | sqrt(period Rogers-Satchell variance) | log-return/period | DERIVED | `TechnicalEngine.State.result` |
| `yang_zhang_variance` | sample overnight variance+k*sample intraday variance+(1-k)*RS; k=.34/(1.34+(n+1)/(n-1)) | log-return^2/session | DERIVED | `TechnicalEngine.State.result` |
| `yang_zhang_volatility` | sqrt(Yang-Zhang variance) | log-return/session | DERIVED | `TechnicalEngine.State.result` |
| `interval_volume` | qualified completed candle volume | shares | REPORTED | `TechnicalEngine.State.result` |
| `session_volume` | sum qualified slots from session open | shares | DERIVED | `TechnicalEngine.State.result` |
| `cumulative_volume_delta` | same-generation contiguous cohort counter change | shares | DERIVED | `Microstructure.inspect` |
| `rvol` | session volume / prior sessions same-slot median | fraction | DERIVED | `TechnicalEngine.State.result` |
| `interval_rvol` | interval volume / prior sessions same-slot median | fraction | DERIVED | `TechnicalEngine.State.result` |
| `median_slot_cumulative` | past-only comparable same-slot cumulative median | shares | DERIVED | `TechnicalEngine.State.result` |
| `median_slot_interval` | past-only comparable same-slot interval median | shares | DERIVED | `TechnicalEngine.State.result` |
| `turnover_proxy` | C*V of qualified candle volume | INR | PROXY | `TechnicalEngine.State.result` |
| `float_participation` | V/applicable share float | fraction | DERIVED | `TechnicalEngine.State.result` |
| `illiquidity_proxy` | mean of abs(simple return)/(C*V) | return/INR | PROXY | `TechnicalEngine.State.result` |
| `candle_average_proxy` | sum((H+L+C)/3*V)/sum(V) from session open | INR/share | PROXY | `TechnicalEngine.State.result` |
| `candle_average_distance` | C/candle average proxy-1 | fraction | PROXY | `TechnicalEngine.State.result` |
| `provider_average` | provider-reported average traded price | INR/share | REPORTED | `Microstructure.inspect` |
| `provider_average_distance` | last traded price/provider average-1 | fraction | PROXY | `Microstructure.inspect` |
| `bid` | same snapshot best bid | INR/share | REPORTED | `Microstructure.inspect` |
| `ask` | same snapshot best ask | INR/share | REPORTED | `Microstructure.inspect` |
| `midpoint` | (bid+ask)/2 | INR/share | DERIVED | `Microstructure.inspect` |
| `spread` | ask-bid | INR/share | DERIVED | `Microstructure.inspect` |
| `spread_bps` | 10000*(ask-bid)/mid | bps | DERIVED | `Microstructure.inspect` |
| `bid_levels` | valid positive displayed bid levels | levels | DIAGNOSTIC | `Microstructure.inspect` |
| `ask_levels` | valid positive displayed ask levels | levels | DIAGNOSTIC | `Microstructure.inspect` |
| `imbalance_one` | (B1-A1)/(B1+A1) | fraction | PROXY | `Microstructure.inspect` |
| `imbalance_five` | (sum B-sum A)/(sum B+sum A) | fraction | PROXY | `Microstructure.inspect` |
| `imbalance_total` | (reported total buy-total sell)/(total buy+total sell) | fraction | PROXY | `Microstructure.inspect` |
| `weighted_midpoint` | (ask*bid size+bid*ask size)/(bid size+ask size) | INR/share | PROXY | `Microstructure.inspect` |
| `midpoint_displacement` | (weighted midpoint-mid)/mid | fraction | PROXY | `Microstructure.inspect` |
| `book_age` | market cut minus conservative source upper bound | seconds | DIAGNOSTIC | `Microstructure.inspect` |
| `observation_age` | market cut minus source upper bound | seconds | DIAGNOSTIC | `Microstructure.inspect` |
| `processing_delay` | durable witness minus receipt | seconds | DIAGNOSTIC | `Microstructure.inspect` |
| `time_from_open` | observed cutoff relative to segment open | seconds | DIAGNOSTIC | `Microstructure.inspect` |
| `time_to_end` | continuous endpoint minus market cutoff | seconds | DIAGNOSTIC | `Microstructure.inspect` |
| `expected` | evidenced expected slots through market cut | slots | DIAGNOSTIC | `TechnicalEngine.State.result` |
| `available` | contiguous eligible slots found through market cut | slots | DIAGNOSTIC | `TechnicalEngine.State.result` |
| `missing` | expected minus eligible slots | slots | DIAGNOSTIC | `TechnicalEngine.State.result` |
| `relative_benchmark` | company return minus benchmark same-cut return | fraction | DERIVED | `RelativeMath.measured` |
| `relative_peers` | company return minus qualified same-cut peer return | fraction | DERIVED | `RelativeMath.measured` |
| `market_adjusted_return` | company return minus benchmark same-cut return | fraction | DERIVED | `RelativeMath.measured` |
| `sample_covariance` | aligned past-pair centered cross-product divided by n-1 | return^2 | ESTIMATE | `RelativeMath.measured` |
| `pearson` | past sample covariance divided by product of sample deviations | fraction | ESTIMATE | `RelativeMath.measured` |
| `beta` | past sample covariance divided by benchmark sample variance | coefficient | ESTIMATE | `RelativeMath.measured` |
| `residual` | company return minus intercept minus beta times benchmark return | fraction | ESTIMATE | `RelativeMath.measured` |
| `paired_count` | eligible aligned past pairs | pairs | DIAGNOSTIC | `RelativeMath.measured` |

Stable ascending mid-rank with exact Decimal ties and eligible/expected counts is implemented in `RelativeMath.rank`. Real licensing, verified official closes, index feeds/peer construction, externally proven period counts for annualization, exact traded turnover, auction/venue halt evidence, and exchange-order-flow facts require independent evidence. Current received book quality and price source capabilities stay explicit. Index weights, market-wide liquidity, dependent fits and the prediction engine remain separate roadmap work.
