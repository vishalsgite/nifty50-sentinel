# NIFTY 50 Sentinel

NIFTY 50 Sentinel is an independent constituent intelligence and forecasting service for the 50 effective NSE cash equities in the NIFTY 50. Its intended outputs are horizon-specific company forecasts and an explainable NIFTY 50 price-index forecast with expected points and percentage change, calibrated uncertainty, company and sector contributions, and explicit coverage and abstention.

## Repository status

This repository contains the SNT-00 documentation baseline. SNT-01 is queued as a separate implementation phase. Its foundation can use synthetic reference records and import fixtures. Real-data activation, historical evaluation, and claims of predictive skill are gated on evidence. [Phase execution tracker](docs/project/PHASE_EXECUTION_TRACKER.md) · [Known limitations](docs/project/KNOWN_LIMITATIONS.md).

The proposed design gives Sentinel its own deployment, market-data connection, configuration-driven constituent authority, subscription state, storage, feature and model state, and output contracts. BSS remains the sole Kite authentication and session owner. S1 and S2 retain their existing responsibilities, GMIE owns external news and context interpretation, and Service 3 owns its downstream prediction and storage. Sentinel supplies lane C. [Architecture index](docs/architecture/README.md) · [Upstream pins](docs/project/UPSTREAM_REVISIONS.md).

## Start here

| Topic | Document |
| --- | --- |
| Full documentation map | [Documentation index](docs/README.md) |
| Product scope and published research | [SNT-00 research summary](docs/snt-00/SNT_00_RESEARCH_SUMMARY.md) |
| User-facing forecast evidence | [Frontend explainability requirements](docs/product/FRONTEND_EXPLAINABILITY.md) |
| Implementation and acceptance | [Implementation roadmap](docs/snt-00/IMPLEMENTATION_ROADMAP.md) · [Acceptance criteria and risk register](docs/snt-00/ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md) |
| Working in this repository | [AGENTS.md](AGENTS.md) |

The proposed minimum initial predictive qualification gate is a 2% relative reduction in basket Brier score versus the strongest preregistered eligible baseline, with the paired improvement confidence requirement. The long-term objective is sustained incremental out-of-sample predictive value across direction, magnitude, calibration, coverage, freshness, and downstream use. [Evaluation protocol](docs/snt-00/QUANTITATIVE_RESEARCH_AND_EVALUATION.md).
