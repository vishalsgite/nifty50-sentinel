# SNT-00 research summary

**PARTIALLY READY — SPECIFIC GAPS REMAIN.** The code and contract review supports beginning a Sentinel foundation on synthetic 50-member data. A qualified production cohort, documented source/recipient rights, a concurrent live cash feed, real GMIE coverage and measurable incremental predictive value remain unresolved.

The planning workspace is separate from BSS, MBDC, QFAE and GMIE. SNT-00 read pinned objects, reports and public sources and checked relevant local changes separately. Scope was design and implementation readiness. No application implementation, upstream change, production experiment, provider activation, broker authentication, trading activity or data purchase was performed. Runtime results described here come from earlier upstream reports. No Sentinel predictive or throughput experiment was run.

## Reference disposition

| Service | Pin and available reuse |
| --- | --- |
| BSS | Tested `262ff301cb42f79fbd3e12494f56ce6cd3cbd65c`, published baseline `733ce7aa1c9ecae5ec52817a330ecb3b038abc42`. Consume its scoped TLS session status, exact-generation credential, recheck and durable process-claim contracts. Adapt broker-free second-consumer and recovery scenarios. The documented live run gave Sentinel zero slots. [Published handoff](https://github.com/vishal-gite/broker-session-service/blob/733ce7aa1c9ecae5ec52817a330ecb3b038abc42/docs/API.md#sentinel-consumer-handoff) |
| MBDC / S1 | Merged `e0f561c65b5d952fd34f9f9aee60a17399172860`, tested `c8bdbbdc230139776f937e9f690af272dd237f43`. Adapt binary reads, connection/generation fencing, subscription reconciliation, temporal identity, deduplication, partitioning, Postgres/outbox/replay and correction tests. BSS-01L matched 19,411 records for 32 index/derivative instruments. KI-68, the Kafka tail-loss report, full-session coverage and source-to-eligible latency remain acknowledged upstream limitations. [MBDC BSS closure](https://github.com/vishal-gite/market-data-service/blob/e0f561c65b5d952fd34f9f9aee60a17399172860/docs/08-testing/BSS_RELEASE_CLOSURE.md) |
| QFAE / S2 | Reference `35d097dd9b412c791f2fcdb88acaa2399008f316` includes causal windowing, return/range volatility math, numerical oracles, correction/eligibility and timing methods. Adapt pure mathematics and verification to cash equity sources. Derivatives stay in lane A. The published F.4/F.4R test populations and tested application revision are listed in the matrix. [QFAE evidence](https://github.com/vishal-gite/market-analytics-service/blob/35d097dd9b412c791f2fcdb88acaa2399008f316/docs/11-roadmap/NIFTY_F4_F4R_QUALIFICATION.md) |
| GMIE / S4 | GitHub main and local HEAD `06a498ffc26ff93a6edbe96d84d56aad005d46cc`, Phase 4.4A-R.3, checked again after main advanced from `1ffeac81bded9270e5c95ef522f06e7eeeab73b7`. R.3 reports 523 passing tests (94 PostgreSQL) and retained the v1 two-audience traversal of 50 invented companies and three sectors. Approved v2 serves scoped global quote context in a production-shaped fixture with invented evidence. The constituent audience received metadata under its tested grant. Real company/sector intelligence remains unavailable. [R.3 evidence](https://github.com/vishal-gite/global-market-intelligence-engine/blob/06a498ffc26ff93a6edbe96d84d56aad005d46cc/docs/status/phase-4.4a-r.3.md) |

The [reuse matrix](EXISTING_PLATFORM_REUSE_MATRIX.md) gives exact source and test inventory, adaptation decisions and required checks. The [contract companion](UPSTREAM_AND_DOWNSTREAM_CONTRACTS.md) traces GMIE page and grant layers, clock precision, forecast horizon compatibility and the approved R.3 v2 scope. The fixture authorization has finite scope, with 540 inner grants for two synthetic datasets and 53 total targets plus a shared exchange scope for each dataset and permission field. The fixture division into five company scopes and one sector scope per audience is viable for an engineering test. It establishes no production grant or coherent multi-page production snapshot.

## Product and financial design

Use versioned evidence to bind all 50 effective NSE cash listings, including bank equities, to canonical ISIN/listing IDs, issuer aliases, broker tokens, sector and qualified index weight editions. Day market features use verified same-basis cash snapshots, issuer statements and corporate actions use their original publication/availability, and external evidence depends on entitled GMIE scope. Input and time coverage determine usability. A bounded V1 model issues predictions for explicitly named horizons, while individual company records and basket arithmetic report partial/withheld inputs and why.

Forecast same-session changes at 1, 5, 15, 25, 30 or 60 minutes and through the qualified remaining continuous segment. Evaluate official close and next-session targets separately. The revised December 2026 closing-auction timetable makes that distinction operationally important. Weight constituents by effective adjusted shares and the price-index divisor or a separately qualified authoritative-weight approximation. Use the original complete weight denominator, residual against observable index levels, and common-shock-aware company forecasts. Forecast mean points/percent and calibrated ranges with drivers, direction probabilities, model identity and abstention metadata. [NSE Indices methodology](https://www.niftyindices.com/Methodology/Method_NIFTY_Equity_Indices.pdf) · [NSE December CAS circular](https://nsearchives.nseindia.in/content/circulars/CMTR77754.pdf).

## Feasibility and cost

Kite paid Connect documents ₹500/month per key, including market-data WebSockets and historical candles. Using the existing paid key could have zero additional subscription cost if approved scoped rights and slot/REST limits cover Sentinel. Cash FULL supplies price, trade and observation clocks, cumulative volume and displayed depth. Exchange-wide sequences, participant attribution and historical depth remain unavailable from that interface. Public NIFTY authority pages and licensed constituent products exist, and exchange/issuer financial and action disclosures are documented. The direct NIFTY constituent CSV could not be opened by the research tool. Current effective rows and source-side permissions are still required to qualify a manifest. [Kite pricing](https://support.zerodha.com/category/trading-and-markets/general-kite/kite-api/articles/kite-connect-api-faqs) · [Kite streaming](https://kite.trade/docs/connect/v3/websocket/) · [NSE Indices data subscription](https://www.niftyindices.com/offerings/data-subscription).

Open source questions are the right to store, process, train on and internally release derivatives of Kite and index data, exact historical members/weights/shares/divisor and vintages, past exchange/filing release times and action treatment, broker coverage of former constituents, and GMIE real provider/recipient scope. The [source comparison](DATA_SOURCE_FEASIBILITY_AND_RIGHTS.md) includes published exchange cost examples, lower-cost alternatives and plan-level unknowns. Upstox's general policy explicitly covers private analytics, storage and ML on covered market data. This does not independently settle each issuer/news data product, provider activation or multi-service release. [NSE website terms](https://www.nseindia.com/static/nse-terms-of-use) · [Kite terms](https://kite.trade/terms/) · [Upstox usage policy](https://upstox.com/developer/api-documentation/api-usage-policy/).

## Operational and research choices

Proposed implementation uses one Java 21/Spring Boot service, independent BSS consumer/snapshot socket, fenced and idempotent PostgreSQL/TimescaleDB journal, bounded in-process state and inference, and a SQL transactional outbox with Kafka delivery. Python is reserved for as-of research and reproducible candidate artifacts. Service 3 consumes lane C independently of S1/S2 and GMIE lanes. Candidate feature and model families can abstain independently while preserving source and uncertainty.

Start with no-change, historical conditional and index-only baselines. Compare regularized direct basket and pooled bottom-up company and sector models before gradient boosting or temporal models. Use causal cross-sectional ablations, independent numerical oracles, synchronized forecast distributions and block/chronological inference. Require untouched out-of-sample paired improvement with calibration/coverage, and separately test A+B versus A+B+C with forecast artifacts generated strictly out of fold. Opening and closing regimes, missed inputs and failure periods remain visible. No accuracy percentage is forecast as a product promise.

Candidate pilot acceptance includes p99 durable-visible latency ≤250 ms at a sustained 250 observations/s, p99 inference ≤100 ms for the cohort and p99 cut-to-consumer ≤1 s in a controlled environment. Workloads cover 50, 100, 250, 500 and 30-second 1,000/s bursts, recovery and coexistence with S1. Market data freshness, durability and exact source-to-availability clocks are separate tests. Proposed primary 5- and 15-minute statistical criteria require ≥2% relative basket Brier skill over the strongest declared baseline with positive paired lower bound, noninferior magnitude, usable coverage and calibrated intervals. Proposed thresholds and feature/target defaults are planning choices and must be frozen before final scoring.

## Sequence and owner decisions

Implement authority (SNT-01) first. Then independently qualify live acquisition (02) and historical/corporate-action data (03), followed by technical/statistical mathematics (04), structured financial evidence (05) and the GMIE adapter (06). Build observed basket intelligence (07), point-in-time datasets/baselines (08), qualified forecasts (09), runtime/Service 3 integration (10) and integrated acceptance (11). SNT-05/06 real evidence gates apply to corresponding enriched profiles independently of core market-only research.

Owner decisions are the legal data/recipient rights and budget, BSS/shared REST allocation and authorized concurrent live or recoverability tests, durable deployment scope, production GMIE and Service 3 permissions, and the statistical/operational policy and close target accepted before any release claim. The proposed planning workspace, continuous-session-first target, market-only-first model sequencing and example numerical gates are explicit planning decisions.

## Document index

1. [Product requirements](PRODUCT_REQUIREMENTS.md)
2. [Existing platform reuse matrix](EXISTING_PLATFORM_REUSE_MATRIX.md)
3. [Financial parameter catalogue](FINANCIAL_PARAMETER_CATALOGUE.md)
4. [Data source feasibility and rights](DATA_SOURCE_FEASIBILITY_AND_RIGHTS.md)
5. [System architecture](SYSTEM_ARCHITECTURE.md)
6. [Forecast targets and mathematics](FORECAST_TARGETS_AND_MATHEMATICS.md)
7. [Quantitative research and evaluation](QUANTITATIVE_RESEARCH_AND_EVALUATION.md)
8. [Performance and capacity plan](PERFORMANCE_AND_CAPACITY_PLAN.md)
9. [Upstream and downstream contracts](UPSTREAM_AND_DOWNSTREAM_CONTRACTS.md)
10. [Acceptance criteria and risk register](ACCEPTANCE_CRITERIA_AND_RISK_REGISTER.md)
11. [Implementation roadmap](IMPLEMENTATION_ROADMAP.md)
12. SNT_00_RESEARCH_SUMMARY.md (this document)
