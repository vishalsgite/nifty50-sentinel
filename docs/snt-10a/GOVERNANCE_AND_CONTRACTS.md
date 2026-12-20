# Model registration and point-in-time contracts

The installer must verify the deployment source revision, build the private installation from a protected SNT-09B-R registration and pin the catalog SHA-256 out of band. The catalog pins each immutable cut and model document. The loader checks file sizes, digests, schema, exact model/horizon selection, edition, training and calibration masks, numerical versions and original model registration. JSON contains ordinary data. The HTTP caller has no artifact path or feature upload. The model and cut registrations live in PostgreSQL with publication, expiry, revocation and optional predecessor and successor. The synthetic authority clock is distinct from installation expiry and actual result visibility.

The approved runtime profile is MARKET_ONLY with PRIVATE_SYNTHETIC authority. The fixture builder uses an invented effective roster, new predecision observations, independently registered index evidence and Java technical and basket calculations. It checks source clocks, book validity, required history and exact phase authority through the corrected research joins. A historical replay fixture preserves its original source and decisions under an explicit replay disposition. The production company-state and basket projection remains disabled pending operational grant, feature parity and freshness evidence. The 2% relative Brier criterion remains in force.

All paths start with /api/private/v1/forecasts and require the configured bearer.

| Method and path | Response |
| --- | --- |
| GET /catalog | Installed model and cut identities, configured horizons and current eligibility |
| GET /readiness | Warm worker and storage availability with bounded pending count |
| POST at root | Exact cut, model, horizon and profile query parameters. Returns an idempotent job identifier |
| GET /{id} | Queue state, attempts, reason, actual publication clock and predecessor |
| GET /{id}/result | Complete committed result, selected model, alternatives, quality and attribution |
| GET /{id}/subjects/{listing} | Exact listing or registered index output and separate outcome disposition |
| POST /authority/{id}/revoke | Irreversibly withdraw an installed fixture cut or model grant |

The prototype bearer is scoped to one trusted installation operator. It grants read, schedule and synthetic revocation authority. Expiry and revocation withhold result bodies. A pending visibility witness returns conflict, overload returns 429, and unavailable storage returns 503. Active readiness requires healthy storage and at least one warmed worker. Forecast identity and input source rights are checked again on readback.

The driver reports the original decision and session, exact configured target and settlement, exchange and publication lineage, horizons and price bases. Company outputs include canonical identity, anchor, conditional probabilities, mean and median prices, return quantiles, movement uncertainty, observed and expected index contribution, technical revision and explicit missingness. Index estimates include direct references, bottom-up with dependence, product diagnostic and hybrid where available. Selected-index withholding is retained when an alternative is available. Original weight and uncovered weight remain visible. Sector and company points reconcile with an explicit index tracking bridge. The worker derives all probability and quantile fields from one law per forecast. Java checks the binding, finite values, support, mass, CDF consistency, level conversion, interval endpoints and contribution arithmetic.
