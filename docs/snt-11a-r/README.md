# SNT-11A-R prospective synthetic integration

The prospective profile freezes an operational decision automatically from Sentinel's normalized cash journal and independently authorized benchmark store. It uses the existing fitted market-only model, scheduled workers, Java publication validation, forecast authority, and recipient-scoped Lane C outbox. The existing fixture, replay and diagnostic entry points retain separate contracts.

## Findings and implementation crosswalk

| Finding | Reuse | SNT-11A-R change |
| --- | --- | --- |
| F-01 Diagnostic output never reached inference | Market journal, reference, technical engine, basket engine and forecast scheduler | The isolated prospective scheduler seals one SQL cut per decision and installed model. Admission creates all configured horizon jobs in the same transaction |
| F-02 Static catalog | Historical artifact checks, training/calibration identities, warm Python subprocess and independent Java output validation | A prospective request carries an immutable checksummed SQL body through the private subprocess pipe. The HTTP submission route still resolves installed fixture IDs. Java validates output against operational authority, source proof and numerical conservation |
| F-03 Six versus seven positions | Qualified same-source cash and independent benchmark observations | The six-price lag grid ends at the decision anchor. The separate trailing five-minute attribution uses positions n?6 and n?1. The technical prefix starts at the session opening and ends at n?1 |
| F-04 Research and operational time | Frozen estimator, per-listing normalization, covariance, interval and reconciliation math | Synthetic serving protocol SNT11AR-SYNTHETIC-1 validates an actual 160-minute qualification session and uses genuine journal receipt and witness times. Original offline proofs, revision generators, horizons and holdouts retain their historical scope |

## Clock, authority and lifecycle

The cutoff is the selected continuous session minute. Cash uses exact exchange and last-trade timestamps, actual journal receipt, and the durable SQL witness. Benchmark lookup uses the installed independent authority, calendar and revision head. A quote seen at or after the cutoff is excluded even when it carries a valid exchange timestamp. The context window ends one minute earlier. Its source evidence must already have been durable by that earlier boundary. SNT11AR explicitly permits deterministic feature calculation after the decision over this frozen eligible population. The persisted feature calculation timestamp is the actual assembly clock.

The qualified synthetic input policy allows an opening tape to be received before the later context boundary. The driver delivers that tape with actual current receipts. The historical research registration used a stronger per-bar packet deadline and a fixed research-generation date. Java checks the effective roster against the installed model listing, issuer, company, security, ISIN, sector, original weight, effective shares and divisor. The bundled general-purpose 2,000 divisor fixture is ineligible for the frozen 500-divisor model. The package scenario installs an explicit synthetic reference edition matching the 500-divisor policy. The independent index remains independently generated.

The cut ID is the SHA-256 digest of the frozen UTF-8 payload. Its source revision list, reference, weight basis, approvals, feature lineage and authority are kept with the exact prediction cut. The database protects cut bodies until authorized retention expiry. The worker receives a privately bound model/cut/horizon request, and uses frozen fitted support. The claim, prepare, visibility witness and Lane C transport recheck current source and model authority. Source withdrawal closes linked grants without rewriting historical forecasts. The existing outbox carries scoped invalidation records. The target deadline is checked at execution and publication, including remaining-session forecasts. Outcome settlement and training eligibility remain separate.

## Compatibility matrix

| Registered cells | Input and calculation |
| --- | --- |
| lag1?lag5, ew | Cash or independent index simple fractional returns over six exact qualified observations, latest first. EW uses alpha 0.4 and seeds with the oldest return |
| elapsed, remaining | Minutes from qualified continuous open and to the fixed 160-minute session endpoint |
| rsi, sma_distance, momentum | Existing Java engine, default 14-period RSI, and 20-period SMA distance and momentum over the opening prefix through n?1 |
| realized_variance, range_position | Existing engine rolling 20-return realized variance and session high/low range position |
| interval_volume | One-interval difference in witnessed cumulative volume counters from the same synthetic stream. Missing counters or resets are withheld |
| quote.spread, quote.imbalance | Existing best-price and level-one depth rules over the qualified current FULL observation |
| indexLag, indexEw | Independent index lag and EW matched at the decision |
| peerReturn, peerBreadth, peerDispersion, relative | Equal peer mean, signed breadth, sample dispersion and own minus equal peer mean. Target listing is excluded. Incomplete eligible peer populations withhold affected cells |
| peerLag | Equal peer mean of one-minute qualified lags with the target excluded |
| weight, points, vsIndex | Tier A exposure and observed attribution on n?6 to n?1, with original retained weights and independent index comparison. The forecast exposure uses the current anchor, fixed compatible shares and divisor |
| Financial, GMIE and explanatory context | Existing factual contextual layers remain separate from the MARKET_ONLY predictor schema |

## Installer and operational gates

SENTINEL_FORECAST_PROSPECTIVE_ENABLED defaults off. It requires the isolated integration profile, local private PostgreSQL, the existing forecast and technical configuration, an approved benchmark authority, a 160-minute synthetic calendar, SENTINEL_FORECAST_PROSPECTIVE_APPROVAL, SENTINEL_FORECAST_PROSPECTIVE_EXPIRES_AT and SENTINEL_FORECAST_PROSPECTIVE_CASH_RIGHTS. The default elapsed-minute set is 32,40,48,56,64,72,80,88. The fixture also exercises adjacent elapsed minutes within the allowed support span. The existing isolated Lane C topic, recipient key and Kafka settings apply. Live providers, BSS activation, ordinary acquisition and general messaging remain fenced. The isolated package driver supplies fixture wire transport.

A real-market model will require a separate registered as-of quote selection policy, entitlement, effective shares and divisor, actual exchange hours and halt handling, missingness calibration, compatible training and evaluation populations, and qualified clocks and transport. Synthetic qualification carries no predictive-skill credit. SNT-11B entry remains an independent owner decision.
