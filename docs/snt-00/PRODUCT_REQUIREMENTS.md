# NIFTY 50 Sentinel product requirements

SNT-00 planning baseline · 18 December 2026 · Independent constituent intelligence and forecasting engine.

## Outcome and initial scope

Sentinel gives Service 3 an independently derived view of the 50 cash-equity constituents effective for a given NSE decision. A consumer can read the expected direction, points and percentage change of the NIFTY 50 price index, all three direction probabilities, calibrated prediction intervals, the participating constituent and sector contributions, and the reason a forecast was issued or withheld. The product must add measurable out-of-sample information beyond past index prices and existing upstream lanes. The [research protocol](QUANTITATIVE_RESEARCH_AND_EVALUATION.md) defines that test. No forecast, model skill, data entitlement or operating capacity has been established in SNT-00.

The product covers each effective NSE constituent security, including bank equities. The NIFTY 50 cash index is a separate benchmark instrument used for anchors and outcomes. Matching it does not add a 51st constituent. BANKNIFTY derivatives and individual-company derivatives are outside the product universe. Sentinel serves analysis and forecasts. Its deployment has an explicit read-only network and broker operation allowlist. BSS remains the sole Kite session owner, S1 owns its existing market/derivatives acquisition, S2 owns derivative analytics, GMIE owns external intelligence, and Service 3 owns final futures/options prediction. Sentinel owns its independently acquired equity snapshots, constituent reference and structured fundamentals, market and company analytics, training state, and lane C contracts.

## Product requirements

| ID | Requirement and acceptance witness |
| --- | --- |
| PR-01 | Represent 50 distinct effective current members under a qualified authority edition. Resolve issuer, security, ISIN, exchange/segment/series, local listing ID, Kite token, symbols and aliases independently. Prove addition, removal, rename, ISIN succession, relisting, temporary suspension and token reuse at effective and knowledge boundaries. A qualified official exceptional cohort is preserved as evidence, and the initial 50-required forecast policy withholds basket forecasts during the exception. |
| PR-02 | Carry effective shares/IWF/divisor and per-company sector and weights when entitled, with source and tolerances. Identify approximation tier, weight anchor instant and price basis. Prove all count and weight conservation on exact synthetic fixtures and measure residuals against independently observed NIFTY spot. |
| PR-03 | Run a separately scoped BSS consumer and own an independent Kite socket and desired subscription set. Show transport, desired, dispatched, observed FULL and fresh counts in separate dimensions. Qualify all 50 wire dispositions independently. Preserve per-security order, admitted data durability, replay and unknown gaps. |
| PR-04 | Distinguish observable retail snapshots, own snapshot-derived bars and vendor historical candles. Store revisions and source clocks. Support immutable first-available and corrected research views where licensed. Classify suspect clocks, late samples, partial coverage, right-closed rows and origin discontinuities explicitly. |
| PR-05 | Ingest qualified issuer facts, financial templates and corporate actions on slower schedules. Attach edition, consolidation scope, accounting units and release evidence. Values with missing denominators, unreconciled units, corporate-action basis or publisher authority are unavailable. |
| PR-06 | Consume authorized GMIE evidence by exact target, edition, audience and horizon. Separate direct company, sector, macro and market context, recognize the same root claim across feeds, and fit models with and without this lane. Expose unknown coverage and provider and recipient expiry throughout publication. |
| PR-07 | Form immutable decision snapshots at minute cuts. Evaluate 1, 5, 15, 25, 30, 60 minutes and the remaining continuous session. A separate target ID is required for official close or next trading day. Endpoint convention, threshold, interval level, model, feature and calendar revisions travel on each record. |
| PR-08 | Provide company simple-return mean, endpoint-price mean and selected quantiles, up/down/neutral probabilities, relative return, expected index contribution and evidence. Include validity interval and observation quality for every configured subject/horizon, including abstentions. |
| PR-09 | Provide basket forecast in points and percent on the same anchor, common-shock-aware distribution, aggregate and coverage-weight accounting, sector totals, residual and method. Label observed contribution, model expectation and attribution explicitly. |
| PR-10 | Publish lane C append-only logical records through a versioned independent contract. Prove idempotency, correction lineage, expiry, revocation handling, partial batches, replay and point-in-time availability at Service 3 without writing its stores. |
| PR-11 | Prove deterministic calculations, faults and capacity independently of predictive tests. Evaluate out-of-sample baselines, candidate calibration, uncertainty and incremental downstream skill. Gate model promotion by horizon and input mode. Preserve eligibility denominators and freeze the final holdout. |
| PR-12 | Bind acquisition, local persistence, replay, training, explanation and downstream release to evidence of permitted purpose and recipients. Support expiration, restricted evidence handling and derived-artifact lineage. A public data URL or an accessible API supplies availability evidence only. |

## Decision experience

A consumer identifies the decision cut, target end, session segment, benchmark anchor and validity deadline before acting on the forecast as an input. It receives the model distribution and the policy direction, which can be UP, DOWN, NEUTRAL, or UNCERTAIN. ABSTAINED is a separate eligibility state with nullable numbers. The expected sign and most probable direction may differ. The largest signed company/sector contributions include values in points, the contribution method and the unallocated model or residual component. A direct basket model includes an independent company contribution view when available with its own reconciliation basis. Feature attribution explains the model response under specified inputs. It does not establish the cause of a future move.

Health and forecast usability are different signals. Diagnostics distinguish connected, live-observed and age-eligible, exact/approximate reference, available versus stale/missing/conflicting input, forecast-issued weight versus excluded weight, and rights expiry. The consumer continues to receive explicit quality states during failures, including model ineligibility and a forecast whose delivery missed the time budget. All outputs carry immutable identifiers and route-level lineage. [Consumer contracts](UPSTREAM_AND_DOWNSTREAM_CONTRACTS.md) · [Decision mathematics](FORECAST_TARGETS_AND_MATHEMATICS.md).

## Authority and provenance

An installation takes a versioned configuration and checksummed, evidence-bearing imports. Membership, sector, token binding, corporate action, security attributes and weights are separately revised and joined on effective dates and knowledge time. A source's month-end roster or shares freeze does not establish an arbitrary daily historical cohort. Current files, index announcements and supplier editions support different claims. An index reconstitution notice may be usable as a forward-looking catalyst before an effective date, while current membership remains tied to the effective edition. Neither a vendor token nor a normalized ticker creates identity.

Capture timestamps as UTC instants with explicit source precision and India session rule version. Record first observation and durable visibility independently. Append corrections, withdrawals and conflicts. Produce no production output based on ambiguous identity or rights that have expired. Observed zero is distinguished from an unavailable field and from an estimated or proxy value. See the [parameter catalogue](FINANCIAL_PARAMETER_CATALOGUE.md) and [rights matrix](DATA_SOURCE_FEASIBILITY_AND_RIGHTS.md).

## Release stages

| Stage | User-visible capability and admission |
| --- | --- |
| Foundation | Evidence injection, effective 50-member fixtures, read-only authority queries and typed coverage. Candidate live sources remain disabled. |
| Capture and calculation | Independently qualified market capture and deterministic outputs per authorized input family. State can be available while forecast distributions remain withheld. |
| Research | Dataset revisions and chronological out-of-sample comparisons. Backfilled bars, captured snapshots, earnings and GMIE clocks each require their own admissibility. |
| Serving | Only individually qualified horizons and data profiles supply numerical outputs. Service 3 joins lane C as known at its own cutoff. Operator controls promotion, reversion and provider changes. |

[Readiness and owner decisions](ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md) · [Implementation sequence](IMPLEMENTATION_ROADMAP.md).
