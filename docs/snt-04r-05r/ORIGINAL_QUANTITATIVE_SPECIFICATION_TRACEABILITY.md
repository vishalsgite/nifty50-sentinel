# Original quantitative specification traceability

## Source and method

Both local copies of **Indian Options Pricing, Analytics & Strategy Engine Specification.pdf** are byte-identical. The recovered owner PDF contains 29 pages with page footers 1 through 29. The technical reference has no explicit edition or version number. Its PDF creation and modification metadata both read 2026-11-14 02:27:37 UTC, recorded as the source edition marker. SHA-256 is `0ad46e829a99b3047ec22158a9066052a430ebac12e95a1f72c7ef934501f2d9`.

The inventory records independently actionable requirements. Equivalent restatements point to the same definition, while named Greeks, volatility estimators, scenario rows and distinguishable market rules receive separate entries. A strategy template is one requirement containing its legs, payoff, limits, breakeven and policy conditions. The original document remains in local custody. Page numbers refer to the printed pages. Section numbers follow the associated requirement, including where a section continues across pages.

The PDF accounts for **173** inventory rows. **32** apply directly to current Sentinel technical scope and **0** directly to issuer-accounting scope. At the addendum checkpoint, of the current Sentinel rows, **25** have verified executable paths within the stated fixture/test evidence, **4** are partial, and **3** are missing. Several rows reuse a common formula and do not increase the production definition count. One additional PDF row on trade aggression requires data unavailable from cash FULL snapshots. The **8** separately identified SNT-00 entries reconcile scope introduced by the independent Sentinel product. [Executable formulas and trigger map](MATHEMATICAL_FORMULA_CATALOGUE.md) · [Discrepancies and source checks](MATHEMATICAL_ASSUMPTIONS_AND_DEVIATIONS.md) · [Independent verification](FORMULA_LEVEL_ORACLE_VERIFICATION.md) · [Ownership](CROSS_SERVICE_MATHEMATICAL_OWNERSHIP.md)

| ID | PDF page / section | Requirement | Owner | Disposition | Definition, input or qualification link |
| --- | --- | --- | --- | --- | --- |
| Q-01-01 | 1 / §1.1 | NSE/BSE/SEBI market structure and derivative exercise style | S1/reference | External owner | Effective exchange and instrument master, expiry payoff conventions |
| Q-01-02 | 1 / §1.1 | Index cash settlement, expiry price and T+1 banking settlement | S1/reference | Verification or clarification needed | Resolve effective clearing methodology and distinguish index constituent VWAP inputs from index tick VWAP. D01 |
| Q-01-03 | 1 / §1.1 | Stock physical settlement, ITM delivery direction and schedule | Risk Engine | External owner | Call long takes, put long delivers, reverse for short. Qualified clearing obligation |
| Q-01-04 | 1 / §1.1 | Delivery margins, VAR plus ELM and E−4 schedule | Risk Engine | Verification or clarification needed | Current clearing rules and member authority, never a Sentinel price input |
| Q-01-05 | 1 / §1.1 | F&O eligibility, position limits, quarter-sigma order size, delivery value | S1/reference | Verification or clarification needed | Effective exchange master and dated rule evidence |
| Q-01-06 | 1 / §1.2 | Derivative descriptor | S1/reference | External owner | Venue, segment, root, expiry, strike and put/call bound to effective instrument ID |
| Q-02-01 | 2 / §1.2 | Exchange strike grids, dynamic strikes and ATM selection scope | S1/reference | Verification or clarification needed | Dated master, publish points and strike basis |
| Q-02-02 | 2 / §1.2 | Weekly, serial monthly, quarterly and half-yearly listing cycles | S1/reference | Verification or clarification needed | Use expiry and exchange calendar records, including holiday displacement |
| Q-02-03 | 2 / §1.2 | Index derivative notional and regulatory sizing band | Risk Engine | External owner | Per-unit underlying price times lot multiplier, INR. Obtain effective circular |
| Q-02-04 | 2 / §1.2 | Listed lot multipliers and changes | S1/reference | Verification or clarification needed | Current contract master by exchange, product and effective expiry. D02 |
| Q-02-05 | 2 / §1.2 | Tick increment and premium cash outlay | Strategy Engine | External owner | Premium per unit times lot size times lots, INR. Dated contract tick rule |
| Q-02-06 | 2 / §1.3 | CLOB best price and FIFO in a price level | S1/reference | External owner | Exchange matching convention. Quote snapshots cannot prove queue positions |
| Q-03-01 | 3 / §1.3 | Displayed levels and their quantities and order counts | SNT-04 | Executable / checked | B01. Cash FULL packet only, 5 displayed levels per side |
| Q-03-02 | 3 / §1.3 | Best bid and best ask | SNT-04 | Executable / checked | B02. Same eligible observation, bid below ask |
| Q-03-03 | 3 / §1.3 | Midpoint | SNT-04 | Executable / checked | B03. Cash INR/share |
| Q-03-04 | 3 / §1.3 | Stale LTP versus fresh quote | SNT-04 | Executable / checked | B04. Independent source-clock age diagnostics, no quote timestamp substitution |
| Q-03-05 | 3 / §1.3 | Trade aggression and depth sweeps | Authorized-data gap | Missing or restricted | Requires trade-level side and full matching evidence; no inference from displayed orders |
| Q-03-06 | 3 / §1.4 | Participant categories, inventory narratives and hedging frequencies | GMIE | Verification or clarification needed | Treat as contextual hypotheses unless independently supported by entitled aggregation |
| Q-03-07 | 3 / §1.5 | Observed futures basis and changes | S2 / QFAE | External owner | Futures minus contemporaneous spot. Basis changes are independent from modeled carry |
| Q-03-08 | 3 / §1.5 | Option premium response to basis at fixed spot | S2 / QFAE | External owner | First-order delta times compatible futures change, not spot delta indiscriminately |
| Q-03-09 | 3 / §1.5 | Put-flow, event shocks, implied volatility and dealer inventory | Prediction Engine | Later phase | Unvalidated transmission hypothesis with qualified event and options-market evidence |
| Q-04-01 | 4 / §1.5 | Intraday theta and variance-time hypotheses | S2 / QFAE | External owner | Remaining time and differentiated trading/non-trading clock; estimate separately from deterministic calendar |
| Q-04-02 | 4 / §1.5 | Carry with rates and dividend yield | S2 / QFAE | External owner | F = S exp((r−q)T) under the model, include qualified time, curve and dividend basis |
| Q-04-03 | 4 / §1.5 | Quoted spread and relative spread | SNT-04 | Executable / checked | B05. Includes bid/ask bounce example and separate absolute, fraction and bps units |
| Q-04-04 | 4 / §1.6 | Fat tails, jumps and overnight timing assumptions | Prediction Engine | Later phase | Measure kurtosis and discontinuities with qualified samples, no universal constants |
| Q-04-05 | 4 / §1.6 | Smile/skew, risk-premium claims, tick size effects and expiry pinning hypothesis | S2 / QFAE | Verification or clarification needed | Calibrate from entitled options evidence. Fixed-weight settlement claim is invalid. D01 |
| Q-04-06 | 4 / §1.6 | Margin, ELM, exercise STT and calendar offsets | Risk Engine | Verification or clarification needed | Effective rules, tax base and transaction date. PDF rate requires re-verification. D02 |
| Q-04-07 | 4 / §2.1 | Risk-neutral geometric Brownian motion | S2 / QFAE | External owner | Drift r−q and Brownian diffusion sigma in compatible year units |
| Q-05-01 | 5 / §2.1 | Black–Scholes–Merton call and put | S2 / QFAE | External owner | Use discounted spot and strike with standard normal probabilities, INR/unit. D05 |
| Q-05-02 | 5 / §2.1 | BSM d1 and d2 | S2 / QFAE | External owner | Log-moneyness, carry, sigma root T, d2=d1−sigma root T |
| Q-05-03 | 5 / §2.1 | Normal density, CDF and reflection | S2 / QFAE | External owner | Density exp(−x²/2)/sqrt(2pi); integrate and use a numerically stable tail |
| Q-05-04 | 5 / §2.1 | Black–76 call and put | S2 / QFAE | External owner | Discount F and K at same expiry; parity with BSM when consistent carry holds. D03 |
| Q-05-05 | 5 / §2.1 | Black–76 d1 and d2 | S2 / QFAE | External owner | Use ln(F/K) and variance drift, no extra spot cost-of-carry |
| Q-05-06 | 5 / §2.2 | Spot intrinsic of calls and puts | S2 / QFAE | External owner | Positive part of ±(S−K) |
| Q-05-07 | 5 / §2.2 | Time value and forward intrinsic | S2 / QFAE | External owner | V minus stated intrinsic; use discounted forward lower bound for eligible quote domain |
| Q-06-01 | 6 / §2.2 | Rho, vega and maturity monotonicity with fixed spot inputs | S2 / QFAE | External owner | Identify held-fixed variables and boundary conditions, deep ITM puts may lose value as maturity grows |
| Q-06-02 | 6 / §2.3 | Put–call parity and strike-select rule | S2 / QFAE | External owner | C−P = exp(−rT)(F−K), pick comparable mids and check market quality |
| Q-06-03 | 6 / §2.3 | Implied forward from synchronized mids | S2 / QFAE | External owner | F = K + exp(rT)(Cmid−Pmid); shared pair calibration is conditional, no all-strike IV guarantee |
| Q-06-04 | 6 / §2.4 | CRR time steps, up/down and risk-neutral probability | S2 / QFAE | External owner | dt=T/N, u=exp(sigma sqrt(dt)), d=1/u, p=(exp((r−q)dt)−d)/(u−d) |
| Q-06-05 | 6 / §2.4 | CRR terminal stock and call or put payoff | S2 / QFAE | External owner | S u^j d^(N−j), positive part; use compatible exercise and dividends |
| Q-06-06 | 6 / §2.4 | CRR backward pricing and discounted binomial sum | S2 / QFAE | External owner | Discount p-weighted child values. Independently compare to closed form where applicable |
| Q-07-01 | 7 / §2.4 | Discrete dividend tree and numerical Greek cross-check | S2 / QFAE | External owner | Qualified ex-date, amount, price basis and discrete dividend algorithm |
| Q-07-02 | 7 / §2.5 | BSM density identity | S2 / QFAE | External owner | Discounted spot times phi(d1) equals discounted strike times phi(d2) |
| Q-07-03 | 7 / §2.5 | Spot delta and expiry discontinuity | S2 / QFAE | External owner | Derivative in spot, INR/point. Include exp(−qT) for both call and put |
| Q-07-04 | 7 / §2.5 | Spot gamma and ATM small-time behavior | S2 / QFAE | External owner | Delta per point, phi(d1) exp(−qT)/(S sigma sqrt(T)) |
| Q-07-05 | 7 / §2.5 | Theta signs, carry and day scaling | S2 / QFAE | External owner | Calendar theta = −dV/dT /365 for ACT/365. Dividend carry needs own terms. D04 |
| Q-07-06 | 7 / §2.5 | Vega scale | S2 / QFAE | External owner | Value per one sigma percentage point = raw vega /100 |
| Q-07-07 | 7 / §2.5 | Rho scale | S2 / QFAE | External owner | Value per one rate percentage point = raw rho /100 with fixed spot |
| Q-08-01 | 8 / §2.5 | Vanna mixed partial | S2 / QFAE | External owner | −exp(−qT) phi(d1) d2 /sigma, scaled /100. D05 |
| Q-08-02 | 8 / §2.5 | Volga mixed scaling | S2 / QFAE | External owner | Raw vega times d1 d2 /sigma, scaled /10000 for two percentage point derivatives |
| Q-08-03 | 8 / §2.5 | Charm and day scaling | S2 / QFAE | External owner | −dDelta/dT with discount and rate convention, /365 if calendar year is 365 days |
| Q-08-04 | 8 / §2.6 | Implied volatility root and vega monotonicity | S2 / QFAE | External owner | Quote minus model root, evaluate positive tenor and vol with separate expiry status |
| Q-08-05 | 8 / §2.6 | Strict call and put quote bounds | S2 / QFAE | External owner | Discounted no-arbitrage bounds, classify boundary and out-of-bracket quotes explicitly |
| Q-08-06 | 8 / §2.6 | Near/away ATM seeds and Newton iteration | S2 / QFAE | External owner | Approximate model seed and bounded derivative step with raw vega |
| Q-09-01 | 9 / §2.6 | Solver bracket, residual and fallback | S2 / QFAE | Verification or clarification needed | Reproducible convergence requires signed endpoint residuals; report termination status. D04 |
| Q-09-02 | 9 / §2.6 | Worked 26000 CE implied volatility | S2 / QFAE | Verification or clarification needed | Correct 150 INR calibration and iteration prices verified independently. D05 |
| Q-09-03 | 9 / §2.6 | Smile, reverse skew and event IV crush | S2 / QFAE | External owner | Per-expiry quote-derived curvature and empirical event claim, retain strike and tenor |
| Q-09-04 | 9 / §2.6 | India VIX versus individual IV | S2 / QFAE | External owner | 30-calendar-day aggregate index and contract-specific IV require distinct IDs |
| Q-10-01 | 10 / §3.1 | Greek Taylor projection | S2 / QFAE | Verification or clarification needed | Selected spot, vol and time derivative expansion. Missing pure time curvature and vol/time cross derivative. D04 |
| Q-10-02 | 10 / §3.1 | Half-spread execution proxy, flow adjustment, tick rounding | Strategy Engine | Later phase | Scenario model only with effective tick, deliberately signed spread and qualified flow |
| Q-10-03 | 10 / §3.2 | Premium/volatility over-specification and effective forward reconciliation | S2 / QFAE | Verification or clarification needed | 15% theoretical surface and observed 150 INR are different inputs; corrected numerical results. D05 |
| Q-10-04 | 10 / §3.2 | Spot +50 scenario | S2 / QFAE | Verification or clarification needed | Exact vs Taylor with fixed T and IV, flow surcharge hypothetical. D05 |
| Q-11-01 | 11 / §3.2 | Spot −50 scenario | S2 / QFAE | Verification or clarification needed | Exact vs Taylor with fixed T and IV. D05 |
| Q-11-02 | 11 / §3.2 | IV +2 percentage points scenario | S2 / QFAE | Verification or clarification needed | Exact vs Taylor with fixed spot and T. D05 |
| Q-11-03 | 11 / §3.2 | IV −2 percentage points scenario | S2 / QFAE | Verification or clarification needed | Exact vs Taylor with fixed spot and T. D05 |
| Q-11-04 | 11 / §3.2 | One day elapsed scenario | S2 / QFAE | Verification or clarification needed | Exact matured-time change versus local partial derivative. D05 |
| Q-11-05 | 11 / §3.2 | Spot +50 and IV −2 percentage points scenario | S2 / QFAE | Verification or clarification needed | Use cross term in Taylor; verify exact same-base difference. D05 |
| Q-11-06 | 11 / §3.2 | Spot −50 and IV +2 percentage points scenario | S2 / QFAE | Verification or clarification needed | Use cross term in Taylor; verify exact same-base difference. D05 |
| Q-12-01 | 12 / §4.1 | Daily close-to-close sample volatility | SNT-04 | Executable / checked | V01. Qualified daily returns, n+1 observations for n returns |
| Q-12-02 | 12 / §4.1 | Parkinson variance and volatility | SNT-04 | Executable / checked | V02. Complete coherent H/L, scope and lookback retained |
| Q-12-03 | 12 / §4.1 | Garman–Klass variance and volatility | SNT-04 | Executable / checked | V03. Complete OHLC, report period and modeled drift/gap assumption |
| Q-12-04 | 12 / §4.1 | Rogers–Satchell variance and volatility | SNT-04 | Executable / checked | V04. Separate raw estimator used by Yang–Zhang |
| Q-12-05 | 12 / §4.1 | Overnight log-return variance | SNT-04 | Executable / checked | V05. Consecutive compatible prior session with a qualified close |
| Q-12-06 | 12 / §4.1 | Open-to-close log-return variance | SNT-04 | Executable / checked | V06. Separate centered session variance term |
| Q-12-07 | 12 / §4.1 | Yang–Zhang weight and combined volatility | SNT-04 | Executable / checked | V07. n consecutive complete daily bars plus prior compatible close |
| Q-12-08 | 12 / §4.1 | Five daily lookback lengths | SNT-04 | Executable / checked | V08. Defaults 5, 10, 20, 30, 60; configurable, no padding |
| Q-12-09 | 12 / §4.1 | Daily annualization and modeled 252 sessions/year | SNT-04 | Missing or restricted | V09. Declared factor requires separate compatible authority, no annualized field shipped |
| Q-12-10 | 12 / §4.1 | Rolling intraday realized variance | SNT-04 | Executable / checked | V10. Adjacent completed CTS returns across 1-, 5- and 15-minute grids |
| Q-12-11 | 12 / §4.1 | Rolling intraday realized volatility | SNT-04 | Executable / checked | V11. Window square root and separate unit, shall not imply annualization |
| Q-12-12 | 12 / §4.1 | Complete-session realized variance | SNT-04 | Executable / checked | V12. Bounded specially aligned full CTS grid, declared open anchor |
| Q-12-13 | 12 / §4.1 | Complete-session realized volatility | SNT-04 | Executable / checked | V13. Separately identified square root, agreement in fixture on all grids |
| Q-12-14 | 12 / §4.1 | Intraday annualized RV, 375-minute example | SNT-04 | Missing or restricted | V14. Needs a versioned compatible annual scaling and regular-session policy, special days separate. D06 |
| Q-12-15 | 12 / §4.1 | Volatility spread / VRP candidate | S2 / QFAE | Verification or clarification needed | Match implied and realized horizons, volatility-spread proxy differs from variance premium. D06 |
| Q-12-16 | 12 / §4.2 | VIX near/next expiry variance sum and forward correction | S2 / QFAE | External owner | Official NSE methodology, strike wings, quotes and time per term |
| Q-12-17 | 12 / §4.2 | VIX forward, K0, filtered Q and strike spacing | S2 / QFAE | External owner | Official venue-defined selection, edge-strike and interpolation rules |
| Q-12-18 | 12 / §4.2 | VIX clock minute precision and expiry conventions | S2 / QFAE | External owner | Exchange-specific implementation, no Sentinel expiry clock override |
| Q-13-01 | 13 / §4.2 | VIX 30-day interpolation and annualized percent scaling | S2 / QFAE | External owner | Use qualified minutes, weight total variances, scale by 100 after square root |
| Q-13-02 | 13 / §4.3 | Log-moneyness and total implied variance | S2 / QFAE | External owner | k=ln(K/F), w=IV²T |
| Q-13-03 | 13 / §4.3 | Raw SVI and parameter domain | S2 / QFAE | External owner | a+b[rho(k−m)+sqrt((k−m)²+s²)], enforce positivity and admissibility |
| Q-13-04 | 13 / §4.3 | Calendar and butterfly arbitrage constraints and density | S2 / QFAE | External owner | Nondecreasing total variance at fixed forward moneyness, density from discounted strike convexity |
| Q-13-05 | 13 / §4.3 | GARCH residual, innovation and conditional recursion | Prediction Engine | Later phase | omega + alpha epsilon² + beta previous variance, past-only training and stability constraints |
| Q-13-06 | 13 / §4.3 | GARCH stationary variance | Prediction Engine | Later phase | omega/(1−alpha−beta) |
| Q-13-07 | 13 / §4.3 | GARCH Gaussian log likelihood | Prediction Engine | Later phase | −half sum(log 2pi + log variance + residual²/variance) |
| Q-13-08 | 13 / §4.3 | GARCH h-step conditional variance | Prediction Engine | Later phase | Long-run mean plus persistence^(h−1) times first-step deviation |
| Q-13-09 | 13 / §4.3 | Integrated mean GARCH variance over remaining life | Prediction Engine | Later phase | Geometric mean multiplier (1−p^H)/(H(1−p)); no trading use in this phase |
| Q-13-10 | 13 / §4.4 | Net delta and gamma by signed lots | Risk Engine | Later phase | Aggregate compatible contracts, multipliers and held-fixed sensitivities |
| Q-13-11 | 13 / §4.4 | Cash delta and 1% cash gamma | Risk Engine | Later phase | Delta times level, half gamma times squared 1% shock |
| Q-14-01 | 14 / §4.4 | Futures lot hedge rounding | Risk Engine | Later phase | −round(net delta / futures lot) with compatible futures sensitivity units |
| Q-14-02 | 14 / §4.4 | Whalley–Wilmott no-trade band | Risk Engine | Verification or clarification needed | Parameter and units depend on risk objective, transaction costs and position basis. Requires independent validation |
| Q-14-03 | 14 / §4.4 | Dealer gamma exposure and zero crossing | S2 / QFAE | Verification or clarification needed | Call/put OI signed-gamma scenario proxy, no inferred actual dealer inventory |
| Q-14-04 | 14 / §5.1 | General multi-leg terminal P&L | Strategy Engine | Later phase | Sum signed ratio times terminal intrinsic less initial premium, account for multipliers separately |
| Q-14-05 | 14 / §5.1 | General multi-leg pre-expiry mark-to-model P&L | Strategy Engine | Later phase | Sum marked leg value minus entry cost, incorporate per-leg expiry, fees separately |
| Q-14-06 | 14 / §5.1 | Long call and put payoff, bounds, breakeven and trigger rules | Strategy Engine | Later phase | Directional templates. ATR, ADX, EMA and bands supply separately owned inputs, no automated orders |
| Q-15-01 | 15 / §5.1 | Short call and put payoff, bounds, breakeven and trigger rules | Strategy Engine | Later phase | Signed premium/intrinsic. IVP, OI, PCR, volatility spread, delta criteria are experimental |
| Q-15-02 | 15 / §5.1 | Bull call vertical, payoff, maximum amounts and breakeven | Strategy Engine | Later phase | K1<K2, debit, width minus debit, K1+debit, conditional RSI and IV tags |
| Q-15-03 | 15 / §5.1 | Bear put vertical, payoff, maximum amounts and breakeven | Strategy Engine | Later phase | K1<K2, debit, width minus debit, K2−debit, conditional RSI and basis tags |
| Q-15-04 | 15 / §5.1 | Straddle, payoff, bounds and breakevens | Strategy Engine | Later phase | Same strike opposite rights, additive premiums, K±premium. ADX, bandwidth and OI inputs |
| Q-16-01 | 16 / §5.1 | Strangle, payoff, bounds and breakevens | Strategy Engine | Later phase | Outer strikes, summed legs, downside bound and upside unbounded for short loss |
| Q-16-02 | 16 / §5.1 | Iron condor, credit, wing risk and breakevens | Strategy Engine | Later phase | Two spreads, symmetric-width case, K2−credit and K3+credit |
| Q-16-03 | 16 / §5.1 | Iron butterfly, credit, wing risk and breakevens | Strategy Engine | Later phase | Centered short straddle, purchased wings, distinct price pin hypothesis |
| Q-16-04 | 16 / §5.1 | Call butterfly, debit, maximum amounts and breakevens | Strategy Engine | Later phase | 1:−2:1 on equal spacing, wing plus/minus debit, compare with iron payoff after cash flows |
| Q-17-01 | 17 / §5.1 | Calendar spread, near-expiry remaining mark and roots | Strategy Engine | Later phase | Mixed expiries, numerical breakevens, strike is conditional maximum under assumed remaining mark |
| Q-17-02 | 17 / §5.2 | Candidate regime vector and composite utility | Strategy Engine | Later phase | Normalized EV, PoP, margin return, Greek efficiency, regime, liquidity costs with validated score weights |
| Q-17-03 | 17 / §5.2 | Expected P&L integral and quadrature | Strategy Engine | Later phase | Model distribution and 200-node proposal, test convergence and include executed costs |
| Q-17-04 | 17 / §5.2 | Probability of positive P&L | Strategy Engine | Later phase | Integrate only profitable terminal regions under model distribution |
| Q-17-05 | 17 / §5.2 | Expected return on margin | Risk Engine | Later phase | Expected P&L divided by qualified SPAN/ELM requirement |
| Q-17-06 | 17 / §5.2 | Greek efficiency scores | Strategy Engine | Later phase | Theta relative to gamma/variance shock or absolute delta divided by absolute theta; domain guard |
| Q-17-07 | 17 / §5.2 | Liquidity penalty and disqualification | Strategy Engine | Later phase | Relative spread plus depth penalty, bounded positive denominators and OI threshold |
| Q-18-01 | 18 / §6.1 | Cash microprice weighted midpoint proxy | SNT-04 | Executable / checked | B06. Same quote best prices, cross-side weights, INR/share, no fitted predictor |
| Q-18-02 | 18 / §6.1 | One-level displayed imbalance | SNT-04 | Executable / checked | B07. Top signed quantity difference divided by sum, fixture validation documented |
| Q-18-03 | 18 / §6.1 | Five-level displayed imbalance | SNT-04 | Executable / checked | B08. Require five valid levels on each side, proxy with independent fixture |
| Q-18-04 | 18 / §6.1 | FULL cash packet handling and portfolio separation | SNT-04 | Executable / checked | B09. Sentinel-owned decoder and journal; index packet is distinct. D07 |
| Q-18-05 | 18 / §6.1 | Tick hot path, cache choices and ownership | Feature Engineering | Later phase | Architecture example; current Sentinel SQL dispatch cadence and existing services take precedence |
| Q-18-06 | 18 / §6.1 | Per-contract theoretical values and mispricing edge | S2 / QFAE | External owner | Source basis and deterministic forward input; quote mid minus model value |
| Q-18-07 | 18 / §6.1 | Bid, ask, mid and LTP IV variants | S2 / QFAE | External owner | One independent quote basis per solve, flags and tolerance retained |
| Q-19-01 | 19 / §6.1 | Single-pass calculation of eight Greeks and cache publication | S2 / QFAE | External owner | Qualified converged IV and shared terms, contractual or theoretical labels |
| Q-19-02 | 19 / §6.1 | Weighted SVI calibration and illiquid strike interpolation | S2 / QFAE | External owner | Vega/spread² proposal with valid quotes, positive spreads and no-arbitrage constraints |
| Q-19-03 | 19 / §6.1 | Skew and kurtosis metrics | S2 / QFAE | External owner | Define moment domain and price/return/evidence basis |
| Q-19-04 | 19 / §6.1 | 25-delta risk reversal | S2 / QFAE | External owner | Quote/surface call IV minus put IV at paired absolute delta |
| Q-19-05 | 19 / §6.1 | 25-delta butterfly | S2 / QFAE | Verification or clarification needed | PDF leaves definition ambiguous. Surface IV arithmetic versus market butterfly need different IDs |
| Q-19-06 | 19 / §6.1 | IV rank and IV percentile | S2 / QFAE | External owner | Rank range versus empirical percentile, reproducible 252-history basis and tie treatment |
| Q-19-07 | 19 / §6.1 | Open-interest put/call ratio | S2 / QFAE | External owner | Sum put OI / sum call OI on compatible expiry/strike cut |
| Q-19-08 | 19 / §6.1 | Max Pain minimization | S2 / QFAE | External owner | Minimize outstanding payoff over candidate settlement grid, use comparable lots |
| Q-20-01 | 20 / §6.1 | Strategy ranker, risk filters and exposure aggregation | Strategy Engine | Later phase | Version rule inputs and separate risk guard from signal |
| Q-20-02 | 20 / §6.1 | SPAN stress grid and worst-case loss | Risk Engine | Verification or clarification needed | Illustrative grid enumerates only 12 shock combinations; obtain official dated risk arrays. D08 |
| Q-21-01 | 21 / §6.2 | CDF approximation and tails, arithmetic precision and domain | S2 / QFAE | Verification or clarification needed | Owner example uses approximate CDF and truncation; require residual budget and stable tails. D04 |
| Q-21-02 | 21 / §6.2 | Effective maturity one-minute floor and zero-vol/expiry boundary | S2 / QFAE | Verification or clarification needed | Domain and expiry states, modeled floor cannot replace final valuation. D04 |
| Q-21-03 | 21 / §6.2 | Solver fallback result and example code completeness | S2 / QFAE | Verification or clarification needed | Only a partial code excerpt, clamps T and reports fallback as vol. Preserve observed/estimated distinction. D04 |
| Q-22-01 | 22 / §6.3 | Locked, crossed, zero-sided and incomplete cash books | SNT-04 | Executable / checked | B10. Explicit invalid book diagnostics and withholding |
| Q-22-02 | 22 / §6.3 | Stale quote, timestamp tolerance and out-of-band LTP | SNT-04 | Executable / checked | B04. Cash reports independent trade versus quote ages; derivative IV input gate stays with QFAE |
| Q-22-03 | 22 / §6.3 | Adjacent-strike anomaly and multi-update filter | S2 / QFAE | Verification or clarification needed | Experimental 5σ and three-book rule needs timestamp and cross-sectional calibration |
| Q-22-04 | 22 / §6.3 | Derivative estimation and output cadence | S2 / QFAE | External owner | Tick work, 1s, 5s, timed bars and end-of-day proposal scoped to derivative analytics |
| Q-22-05 | 22 / §6.3 | Exact exchange holiday and special session treatment | SNT-04 | Partial | V15. Qualified calendar used, timed bars preserve grid; broader authority and transitions open |
| Q-22-06 | 22 / §6.3 | Effective time, overnight coefficient and year basis | S2 / QFAE | Verification or clarification needed | Separate pricing time and empirical variance time. No calibrated 0.25 implied by a calendar |
| Q-22-07 | 22 / §6.3 | Expiry average fraction and damped volatility approximation | S2 / QFAE | Verification or clarification needed | Conditional arithmetic average exposure is model-specific, cannot define official settlement or variance by fixed fraction. D01 |
| Q-23-01 | 23 / §6.3 | Binary64 for transcendentals, cash decimal and tick rounding policy | SNT-04 | Partial | Code uses integer paise, double analytics and exact Decimal fact normalization in SNT-05; PDF trading-ledger rounding policy separate |
| Q-23-02 | 23 / §7.1 | Initial theoretical and market-fitted model worked example | S2 / QFAE | Verification or clarification needed | Recomputed at 26000, 7 days and r=.065. D05 |
| Q-24-01 | 24 / §7.2 | Six-hour Greek model shock example | S2 / QFAE | Verification or clarification needed | Exact repricing and sensitivity-scaled values verified from both distinct baselines. D05 |
| Q-24-02 | 24 / §7.2 | Hypothetical market price versus theoretical move | Strategy Engine | Later phase | Half-spread and flow adjustments are illustrative and unobservable here |
| Q-25-01 | 25 / §7.3 | Worked quote midpoint and microprice | SNT-04 | Executable / checked | B11. Midpoint 186.90 from supplied prices; displayed quantities required before inferring 186.98. D07 |
| Q-25-02 | 25 / §7.3 | Worked projected/market IV, updated Greeks, log-moneyness and w | S2 / QFAE | Verification or clarification needed | Use disclosed model and forward; verify metadata and corrected figures. D05 |
| Q-25-03 | 25 / §7.3 | Lot mark P&L and hedge trigger | Risk Engine | Later phase | Premium change × effective lot; no outbound order action |
| Q-25-04 | 25 / §8.1 | Structural forecast of spot, IV and quote residual | Prediction Engine | Later phase | Pack future drivers into pricing model with correct expiry basis; no leakage from contemporaneous predictions |
| Q-26-01 | 26 / §8.2 | Absolute and normalized cash microprice displacement | SNT-04 | Executable / checked | B12. Absolute INR/share and normalized fraction, inherit all quote gates |
| Q-26-02 | 26 / §8.2 | Quote bounce and market-flow proxies | SNT-04 | Partial | B13. Observed spread and depth proxies available; aggressor TFI unsupported from snapshots |
| Q-26-03 | 26 / §8.2 | Futures basis velocity and ATM straddle velocity | S2 / QFAE | External owner | Timestamp-aligned derivative state changes |
| Q-26-04 | 26 / §8.2 | HAR-RV and feature sample intervals | Prediction Engine | Later phase | Use qualified realized inputs and forecast out of sample, no fitting in SNT-04 |
| Q-26-05 | 26 / §8.2 | Multi-resolution realized variance ratios | SNT-04 | Missing or restricted | V16. Need synchronized same-start/same-end eligible grids and positive denominator; no mismatched rolling ratio |
| Q-26-06 | 26 / §8.2 | OI/volume and PCR velocities | S2 / QFAE | External owner | No causal short-covering labels from OI changes alone |
| Q-26-07 | 26 / §8.2 | VWAP distance, cumulative volume, relative volume and momentum | SNT-04 | Partial | B14–B16. Explicit ATP/VWAP proxy and qualified counters; live exact candle volume unavailable |
| Q-26-08 | 26 / §8.2 | Time-of-day seasonality, 30m models, skew z-score | Feature Engineering | Later phase | Prior qualified slots, frozen training, no literal U-shape or future data |
| Q-26-09 | 26 / §8.2 | India VIX versus ATM IV, term slope, GEX distance | S2 / QFAE | External owner | Aligned derivatives, scale and evidence; prediction testing later |
| Q-26-10 | 26 / §8.2 | Constituent breadth and heavyweight factors | SNT-07 | Later phase | Synchronized eligible index cohort and effective weights. C03 |
| Q-26-11 | 26 / §8.2 | 60-minute MC/quadrature, ARX term structure and decay | Prediction Engine | Later phase | Use qualified distribution and market-specific time; horizons versioned |
| Q-26-12 | 26 / §8.3 | News jumps, displayed liquidity reliability and near-expiry gamma limits | Prediction Engine | Later phase | Empirical use only, no blanket market or effect assumptions |
| Q-26-13 | 26 / §8.3 | Walk-forward forecast errors and accuracy gates | Prediction Engine | Verification or clarification needed | Weighted RMSE specified incorrectly, Spearman significance needs effective sample size, separate losses. D09 |
| Q-27-01 | 27 / §9.1 | European style and weekly listing limits | S1/reference | Verification or clarification needed | Pin current contract and venue rules, use expiry master as primary instrument authority |
| Q-27-02 | 27 / §9.1 | Expiry weekday and shift rules | S1/reference | Verification or clarification needed | NSE/BSE effective rules and venue calendars, see D02 |
| Q-27-03 | 27 / §9.1 | Lot sizes, strike grids and derivative tick sizes | S1/reference | Verification or clarification needed | Versioned instrument/date binding, no snapshot price-code assumptions. D02 |
| Q-27-04 | 27 / §9.1 | Trading hours, CTS, settlement and margin table | S1/reference | Verification or clarification needed | Dated session metadata and distinct cash, derivatives and auction boundaries. D01/D02 |
| Q-28-01 | 28 / §9.2 | Binding market rules versus statistical assumptions | S1/reference | Verification or clarification needed | Verify settlement, tax, tick, lot and expiry authority separately from model inputs |
| Q-28-02 | 28 / §9.3 | NSE/SEBI/India VIX source provenance | S1/reference | Verification or clarification needed | Retain cited rules as historical leads and reconcile with superseding circulars |
| Q-29-01 | 29 / §9.3 | BSE/BSE notice and periodic lot review references | S1/reference | Verification or clarification needed | Exact notice version and contract transition need venue verification. D02 |
| SNT00-01 | SNT-00 A/B | Return population and sample variance | SNT-04 | Executable / checked | V17. Divisors n and n−1, same adjacent log returns |
| SNT00-02 | SNT-00 A/B | Trend, range and momentum indicators referenced by strategy illustrations | SNT-04 | Executable / checked | B16. EMA/SMA, Wilder RSI/ATR/ADX, bands and opening range |
| SNT00-03 | SNT-00 C/D | Issuer reporting, company ratios, capital structure, per-share and earnings | SNT-05 | Partial | C01. Financial valuation and disclosure contracts; no company statement ratio formula appears in the PDF |
| SNT00-04 | SNT-00 C/D | Point-in-time cash equity cap and float basis | SNT-05 | Partial | C02. Basis-matched price and shares, free-float and action evidence |
| SNT00-05 | SNT-00 D/E | Qualified events, macro, sector exposure and external volatility context | SNT-06 | Later phase | C04. Versioned GMIE delivery plus independently owned exposure; no predictive or sentiment claims here |
| SNT00-06 | SNT-00 F | Weight, divisor, points, breadth, dispersion and concentration | SNT-07 | Later phase | C03. Official weight and scope, preserve missing weight |
| SNT00-07 | SNT-00 F | Sector/index relative strength, beta, covariance and idiosyncratic returns | SNT-04 | Partial | C05. Tested mathematical primitives; synchronized runtime cohort dispatch is open |
| SNT00-08 | SNT-00 F | Dependence-aware aggregation and forecast uncertainty | Prediction Engine | Later phase | C06. Validate later forecasts with past-only distributions, no claimed empirical improvement |

## SNT-04R/05R-C checkpoint

Q-12-09 and Q-12-14 have versioned synthetic annualization and independent Decimal tests. Q-26-05 has aligned 1m/5m/15m ratio arithmetic, per-grid source evidence, a session-end assembly path and independently scored edge cases. The original dispositions above are retained as the addendum baseline. Runtime portfolio breadth for these new calculation variants is tracked in the [closure](../snt-04r-05r-c/MATHEMATICAL_CLOSURE.md).

The [SNT-06 GMIE wire catalogue](../snt-06/INTELLIGENCE_PARAMETER_CATALOGUE.md) and [acceptance matrix](../snt-06/CONSOLIDATED_ACCEPTANCE_MATRIX.md) record fixture coverage and the independent release gates for external intelligence. They preserve the quantitative specification and its existing dispositions.

SNT-06R maps every original requirement row to its preserved baseline and current responsibility. The warm-session volume, prior-session, annualization and financial historical-knowledge evidence are listed separately from operational gaps. [SNT-06R crosswalk](../snt-06r/evidence/quantitative-crosswalk.json) and [mathematical completeness](../snt-06r/CORE_MATHEMATICAL_COMPLETENESS.md).
