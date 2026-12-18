# Sentinel implementation roadmap

SNT-00 produces design and qualification plans. The phases below are future execution scopes in Sentinel's own repository/deployment. Quantitative limits are proposed, with central definitions in the [gates and risk register](ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md). Record a phase ledger with pinned revisions, evidence hashes, test inputs, actual commands/results, unmet limits and allowed dependencies. A gated optional input family does not permit pretending it was exercised. Furnish a scope-specific partial exit when useful engineering passes.

```mermaid
flowchart LR
    F["01 Authority"]
    L["02 Independent live acquisition"]
    H["03 History and actions"]
    T["04 Technical mathematics"]
    C["05 Fundamentals and catalysts"]
    G["06 GMIE"]
    B["07 Basket"]
    D["08 PIT data and baselines"]
    P["09 Forecasting"]
    S["10 Serving"]
    Q["11 Integrated qualification"]
    F --> L
    F --> H
    L --> T
    H --> T
    F --> C
    F --> G
    T --> B
    H --> B
    B --> D
    C -.-> D
    G -.-> D
    D --> P
    P --> S
    S --> Q
```

Dotted paths are enabled when evidence supports the corresponding optional enriched research profiles. A complete release of the enriched product requires their own qualification.

## SNT-01 · Foundation and constituent authority

- **Scope/dependencies** — Establish independent project and configuration for the approved equity/benchmark boundary. Use SNT-00 interface and rights profile. Stage membership/listing, sector and exchange calendar source formats, evidence hashing, bitemporal keys, supersessions and authorization checks. Synthetic fixtures can begin before access to real data.
- **Deliverables** — Java 21/Spring Boot foundation, independent database migrations/roles, manifest validation and status contract, synthetic authority spanning 50 names and admission/revision examples, source receipt and rights inventory, reconciliation/report command, and audited plans for licensed source ingestion. No hardcoded constituents.
- **Acceptance/test** — Exactly 50 distinct eligible listing/security slots per complete fixture, bijective Kite mapping for applicable active members, full coverage classification and 100% equality to expected before/after matrices across UTC/IST. Weighted support checks fraction bounds and closure within max(1e-8, sum of documented per-weight half-ULP). Use additive migrations on disposable PostgreSQL. Test two listings of one ISIN, reissued token, annual/ordinary rebalance, symbol/ISIN succession, missing effective times, right expiry, conflict and malformed import, and preserve actual official exception status.
- **Exit/failure** — G1 fixture acceptance and reproducible as-of snapshot proof. Release of real authority needs an entitled dated 50-member cross-check plus namespace and price-calendar rights. Unqualified real manifest blocks live activation without blocking fixture work.

## SNT-02 · BSS integration and independent live acquisition

- **Scope/dependencies** — SNT-01 identities/ACLs. Implement Sentinel BSS exact v1 consumer, scoped TLS deployment config, charge/fence-aware client, snapshot decode and canonical journaling, independent generation/transport subscription ledger. Use synthetic BSS/Kite fixture first.
- **Deliverables** — Market-only wire path, reference-based all-50 subscription reconciliation including removal and benchmark policy, persistence/replay and metrics, protected control/status, recorded shared quota proposal.
- **Acceptance/test** — Independent packet builder checks every relevant cash FULL field and both clocks on all 50, independently match received/accepted/duplicate/rejected/quarantined. Require zero unacceptable book/capability conversions, out-of-scope admissions, stale generation admissions, duplicate committed IDs or unexplained local gaps. Exercise heartbeat, delayed or pending upgrade, typed rejection/outage, stale status, close/suspended process fence, complete subscription restoration, concurrent S1 fixture, DB deadlock/spool replay and exact ID accounting. Run two primary loader/reader witnesses and initial 50/100/s performance paths.
- **Exit/failure** — G2 code/isolated fixture acceptance and clean fail-closed TLS/binding evidence. An authorized pilot with positive allocation must separately prove actual all-50 cash delivery, official benchmark scope, no S1 regression and audited release. A lack of credential/rights/claim returns a typed unavailable state.

## SNT-03 · Historical and corporate-action-aware data

- **Scope/dependencies** — SNT-01 identities and calendars, BSS-authorized distinct execution for history if used. Source grants, raw/adjusted treatment and label availability definition from G3. Independent archival sources can be assessed without the live socket.
- **Deliverables** — Bounded rate-controlled cash candle retrieval/import, coverage and revision tables, source and adjustment versions, approved issuer action ingest, as-of raw/adjusted views and report on former-member reach. Build explicit history/projection basis IDs.
- **Acceptance/test** — Synthetic exact OHLCV and split/bonus math, ≥10 distinct dated representative sessions in first entitled source proof, with at least two audited real action cases when available (or record that real action examples remain pending). Require 100% expected disposition of requested instrument-date windows and zero silently adjusted/bridged unknowns. Test right expiry, 429/timeouts, stale token, duplicate/empty ranges, YTD/index vs security basis, revised actions and limited amendment without overwrite.
- **Exit/failure** — G3 documented point-in-time vs retrospective history report, direct source rights bound and approved matrix. SNT-08 validates longer time coverage before any empirical claim. Treat historic missing depth as unavailable. Keep unresolved kinds or securities out of applicable qualified target profiles.

## SNT-04 · Technical and statistical mathematics

- **Scope/dependencies** — SNT-02 live/fixture snapshots and SNT-03 bar/basis authority. Implement the causal return, range, momentum, RVOL, book and rolling-statistic foundation. Innovative/slow candidates require explicit evaluation.
- **Deliverables** — Feature IDs and versioned incremental algorithms, warmups, snapshot vs bar settings, independent decimal/numerical oracles and deterministic replay comparison.
- **Acceptance/test** — For ≥100 deterministic independently generated windows plus hand examples, require stable integer/price-scale calculations and float error ≤max(1e-10 absolute, 1e-8 relative) for normalized features or a stricter justified per-feature bound. Check missing/reset/gap/flat/denominator states, asynchronous clocks, same-second ordering and verified action basis. UTC/IST replay produces identical derived IDs and values. Compare incremental vs independent batch math and causal implementation cost.
- **Exit/failure** — G4 passes for retained formulas. Individual experimental features remain disabled for incomplete required inputs, nonfinite values or mismatch. No extrapolation from QFAE equity-unverified paths.

## SNT-05 · Financial statements, valuation and catalysts

- **Scope/dependencies** — SNT-01 effective issuer/sector authority, SNT-03 corporate-action models and entitlement for actual filings. Implement structured fact import and financial formulas for applicable templates. Documented optional company-fundamentals or annual filing data can corroborate provenance where separately permitted. External interpretations remain with GMIE.
- **Deliverables** — Normalized filing/version records, asset/earnings/cash/valuation/sector templates, event-type evidence store and freshness/absence reason catalogue.
- **Acceptance/test** — Cover every listed template with independent fixtures, and at least one qualified issuer filing per enabled real template plus reconcile all 50 to a template/coverage status. Direct filing figures reconcile inside one reported least-significant unit or a documented aggregate rounding bound. Exercise standalone/consolidated mismatch, YTD conversion, negative earnings/equity, dividend and split, restatement after cut, numeric/currency units, absent consensus and withdrawn guidance. None may create fabricated surprise or inferred institutional flow.
- **Exit/failure** — G3/G4 per template. Where representative entitled real data are missing, keep that template in fixtures or content-disabled mode, allowing market-only research.

## SNT-06 · GMIE integration

- **Scope/dependencies** — SNT-01 identity, pinned GMIE contracts and grants. Implement a fixture-compatible v1 boundary, separate R.3 approved v2 quote-context compatibility and explicit unsupported horizon/feature states. Enable a real quote profile only with qualified clocks, exact grants and authorization. Enable company/sector profiles only on an authorized production version with the required data families.
- **Deliverables** — Version/policy snapshots, per-scope cursor/receipt, entity taxonomy match, calibrated consumer age and evidence-root links, coherent page plan, typed source and right failure. No parallel news acquisition.
- **Acceptance/test** — Contract fixtures cover all 50 targets plus effective sectors, within real contract budgets, and zero inclusions of denied/stale/excluded evidence. Verify plan versions and exact target proof, stable IDs, source/recipient expiry, same-cut coherence, timestamp boundary roundtrip at microsecond resolution, partial page, 429/not-before/revocation/shutdown. Measure cohort collection under slow acquisition and reader contention. Prototype sizing target p99 ≤30 s for one authorized cohort cut and horizon, with known valid evidence before decision. No 30/60/remaining substitution.
- **Exit/failure** — G6 real release requires production authority and entitlement spanning all 50, deployed verification and per-horizon contract admissibility. Pin a future commit when available. If blocked, record unavailable/market-only entry and keep the enriched branch disabled.

## SNT-07 · Cross-sectional and basket intelligence

- **Scope/dependencies** — SNT-01/03/04 effective point-in-time membership, weights and prices. Optional enabled SNT-05/06 families are additional evidence, with independent coverage. Implement observed breadth/rotation/dispersion, contribution, dependence and reconstruction diagnostics.
- **Deliverables** — BasketState, per-company/sector attribution, covariance estimates with verified scope, Tier A/B/C/D book and residual assessment.
- **Acceptance/test** — Exact controlled contribution conservation ≤max(1e-8 points, 1e-10 relative), every full and partial mask preserves membership and effective weight accounting. PSD covariance within scale-specific numerical epsilon, test perfect correlation and cancellation. ≥20 entitled paired sessions with G5 real residual limits for Tier A, and predeclared comparable tracking report for approximations. Exercise weights absent/rounded/missing heavyweight, intraday-halt crossing, split/rebalance, asynchronous and stale anchors.
- **Exit/failure** — G4/G5 for the declared basis. A coverage defect cannot be hidden by renormalization or zero-fill. Direct candidate comparisons use the same qualified external index target when available.

## SNT-08 · Point-in-time datasets and baseline models

- **Scope/dependencies** — Qualified history/capture, G3/G4/G5 for selected target and experimental source profile. Optional G6/financial data must have their own grants and true availability. Freeze primary horizons and comparison procedure.
- **Deliverables** — Manifested PIT features and labels per family, immutable splits and a final holdout, trained no-change/historical/conditional index and company baselines, output reproducibility, leak-test report and baseline skill/missingness. 
- **Acceptance/test** — 100% deterministic row/feature/label identities and zero leaks on a deliberately seeded trap suite. Require every known training outcome matured before fit. Purge all overlapping targets and group by session/cut. Propose minimum 240 training, 60 development evaluation/calibration and 60 untouched eligible evaluation sessions with ≥2,000 fixed-horizon paired decisions and ≥100 occurrences/class for real claims. Confirm class distribution by fold and information arrival time. Run past-only feature transform and downstream replay tests.
- **Exit/failure** — Model study may start on labeled market-proxy research. Full predictive gate requires qualifying available data and holdout identified independently. A final holdout cannot be reused for model tuning.

## SNT-09 · Company and basket forecasting

- **Scope/dependencies** — SNT-08 locked baseline protocol. Compare regularized pooled/individual company plus direct and dependent basket models. Separate optional enrichment and compile identity/rights/calibrator policy.
- **Deliverables** — Horizon-bounded CompanyForecast/BasketForecast artifacts, distributions, calibrated intervals and explanation evidence, market-only/enriched ablation report and candidate promotion ledger.
- **Acceptance/test** — Reconcile exact distribution and weight math, sum probabilities to 1 within 1e-10 and 100% coherent quantile order. Inspect fold-specific covariate/residual shifts and holdout group coverage. Proposed basket gates per horizon ≥2% Brier skill with positive adjusted paired lower bound, MAE noninferiority ≤2% confidence margin, WIS no worse, valid coverage ≥95%, 80/90 intervals within ±5 pp and ECE ≤0.05 with sample support. Run dropout and ratio/correlation stress.
- **Exit/failure** — G7 for only horizons and profiles that pass. Inconclusive results keep supported baseline/status outputs in research mode. Controlled rollback and model drift behavior required before promotion.

## SNT-10 · Runtime serving and Service 3 integration

- **Scope/dependencies** — SNT-09 qualified artifact for real serving, or fixture models for contract tests. Consent for internal data scope, lane C and recipient evidence. Independent Sentinel privileges and Service 3-owned consumer.
- **Deliverables** — Signed/checksummed artifact loader, bounded Java inference, schemas/quality and outbox, consumer examples and independent Kafka read verification, authorization and compatible revisions, downstream nested out-of-fold lineage pack.
- **Acceptance/test** — Validate 100% golden corpus record IDs and choice/abstention equivalence, float parity ≤max(1e-8 absolute, 1e-6 relative) for model outputs or declared stricter target-specific tolerance. Bounded inference p99 ≤100 ms at target load, independent read p99 ≤500 ms from outbox commit and complete 50×configured-horizon fixture obligations. Inject duplicate deliveries, new broker epoch, late/missing batch part, incompatible artifacts, and model and source revocation. Count only authorized unexpired forecasts as available. Assert a separate A, B and C temporal join.
- **Exit/failure** — G8/G9 serving and acceptance witness, with no Service 3 storage write from Sentinel. Real lane C downstream uplift claim requires locked independent evaluation at SNT-11.

## SNT-11 · Integrated qualification

- **Scope/dependencies** — Required previous gates for requested production profile. Owner-authorized scope, legal rights, target thresholds and verified infrastructure boundaries, staffed manual BSS and containment plan. Engineering tests exercise no trading.
- **Deliverables** — Whole-scope operational/predictive ledger, independent oracle/quality reports, architecture/resource and recovery evidence, S3 incremental-skill result, remaining disabled features and versioned release/rollback record.
- **Acceptance/test** — Execute 50/100/250/500/1,000/s scenarios and tagged concurrent S1 baseline comparison. Test at least three full continuous-session-equivalent sustained runs in isolated environment and affected failure domains. Under a separately approved prospective plan, verify real all-50 subscription/coverage and actual receipt and exact-scale fields, full-session and recovery qualification, no changes to S1's incumbent state, zero unexplained locally observed dispositions and admitted identity-set equality. Record RTO conditioned on session/slots and expected commit-after-restart, and all qualified source coverage. Meet the registered statistical gates and A+B+C versus A+B result under S3 protocol at predeclared error/coverage limits.
- **Exit/failure** — Publish a gated release only for the evidenced targets, rights, capacities and model profiles. Failure can be a valid prediction outcome. Preserve test and market evidence under its authority and publish precise limitations. No upgrade of S1, BSS or GMIE readiness follows from Sentinel's evidence alone.
