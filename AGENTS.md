# AGENTS.md

This service is part of **Veryathis**. Develop from `C:\Users\vshls\Veryathis\nifty50-sentinel` and publish through `origin` to [the primary GitHub repository](https://github.com/vishalsgite/nifty50-sentinel). Keep owner-local configuration and evidence out of Git.

These instructions apply to NIFTY 50 Sentinel. Sentinel is an independent repository and service.

## Before working

1. Read the [documentation index](docs/README.md), [phase execution tracker](docs/project/PHASE_EXECUTION_TRACKER.md), and [known limitations](docs/project/KNOWN_LIMITATIONS.md).
2. Check the [pinned upstream revisions](docs/project/UPSTREAM_REVISIONS.md), [roadmap](docs/snt-00/IMPLEMENTATION_ROADMAP.md), and the contracts for the authorized phase.
3. Keep work within the requested phase. SNT-01 is the reference foundation. Consult the [current contracts and test evidence](docs/snt-01/README.md) and the [SNT-02 handoff](docs/snt-01/SNT_02_HANDOFF.md) before any separately authorized acquisition work.

## Service and data boundaries

- Use configuration and qualified effective-dated data for constituent membership, identifiers, provider mappings, sector classifications and weights. Retain source editions, effective periods, observation precision, receipt and usable knowledge time.
- Sentinel owns its own equity connection, subscription reconciliation, storage, analytical state and lane C contracts. BSS owns Kite authentication, session issuance, rotation and allocation. Preserve upstream S1/S2/GMIE contracts, incumbent access boundaries and Service 3 storage ownership.
- Preserve raw and adjusted price bases separately. Track corrections as linked revisions. Withhold unsupported, stale, ambiguous, missing and unentitled fields explicitly. Keep missing weight visible using the original known denominator.
- Confirm the exact data rights and recipient scope before operational acquisition, local retention, replay, training or derived publication. Keep credentials and restricted data out of Git. Use synthetic evidence for fixture work.
- Broker operations are limited to the authorized read-only market-data scope. Owner-approved live tests use manual authentication through BSS. Trading, order management, unauthorised provider activation, trust changes and purchases are outside the project baseline.

## Verification

Preserve the twelve published files under `docs/snt-00/`. Record later engineering findings and any design corrections in the applicable implementation documentation. Run `mvn -B -ntp clean verify` for unit tests and the documented isolated database verification for migrations and persistence. Keep integration resources separate from deployed services.

Record what ran, which artifact and data scope it exercised, and the exact cutoff and revisions. Distinguish document checks, deterministic numerical verification, operational qualification, and empirical predictive value. Treat 2% relative basket Brier improvement as a proposed initial qualification floor for a defined evaluation. Update the tracker with evidence, open gates and the next authorized phase. [Evaluation protocol](docs/snt-00/QUANTITATIVE_RESEARCH_AND_EVALUATION.md) · [Acceptance gates](docs/snt-00/ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md).
