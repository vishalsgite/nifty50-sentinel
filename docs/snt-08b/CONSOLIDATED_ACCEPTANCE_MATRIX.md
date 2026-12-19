# SNT-08B synthetic acceptance

[Architecture](SNT_08B_ARCHITECTURE.md) and [operations](INSTALLER_CONFIGURATION_INVENTORY.md). The statistical baseline software is a synthetic implementation candidate. Predictive and production qualification remain open.

| Requirement | Verification and remaining limit |
| --- | --- |
| Book eligibility | Original locked example reproduced. Positive spread retained. Invalid prices, missing or nonpositive quantity, crossed, locked, stale and late books withhold. [Controls](SNT_08A_TARGETED_REMEDIATION.md) |
| Arithmetic shortcut | Recovered 714 of 714 at all nine horizons. Scores excluded from modelling. Original 19,278 profile rows reverified |
| Package to dataset | Two failed attempts retained. Final suite passed five tests, 150 SQL and Kafka observations, 51 new M1 outcomes sealed and three sections revalidated. All 51 negative controls withheld. Clocks for new future packets simulated. [Evidence](evidence/boundary.json) |
| Independent simulation | Three 36-session paths with 288 decision groups each. 396,576 expected targets, 396,252 matured and 324 missing anchors. No unexplained omissions. [Datasets](evidence/datasets.json) |
| Model scope | 50 individual names and one independent index, nine horizons per scenario. Six references plus entity-specific linear and probability models. [Definitions](BASELINE_MODEL_MATHEMATICS.md) |
| Temporal integrity | Grouped rolling and expanding comparisons with one-session embargo and actual endpoint and maturity checks. Late features withheld. Fake holdout mutation leaves fitted registration unchanged. [Split](CHRONOLOGICAL_TRAINING_AND_HOLDOUT.md) |
| Final isolation | One registration replay produced an identical digest. Blind predictions sealed before opening any final labels. [Model lifecycle](MODEL_ARTIFACT_AND_REPRODUCIBILITY.md) |
| Output coverage | 88,128 expected final targets, 88,074 scored, 54 missing anchors. 625,536 variant obligations, 625,023 numeric outputs, 513 missing anchors and zero unexplained losses. [Contract](FORECAST_OUTPUT_AND_PROBABILITY_CONTRACTS.md) |
| Independent checks | 138 Java checks including generated paths, 52 Python tests and five separate package/SQL tests passed. [Metric oracles](METRICS_AND_INDEPENDENT_ORACLES.md) verified 88,074 labels, selected score reductions and refusal of expired, revoked and incompatible sources |
| Attribution | Six market groups compared on 63 common index decisions per horizon, including 55 complete context decisions. G7 and G8 explicitly denied without compatible evidence. [Results](CONSTITUENT_ABLATION_AND_INCREMENTAL_VALUE.md) |
| Inference limits | No primary index comparison passed the paired lower bound. Calibration, sample, source, actual timestamp, operational and predictive gates remain unqualified |
| Next phase | [SNT-09A assessment](SNT_09A_HANDOFF.md) allows owner review for synthetic-only entry. No later phase started |

[Evidence checksums](evidence/SHA256SUMS) cover configuration, aggregate losses, per-class calibration tables, ablations, failure history and uncertainty. No trained weights, private forecasts or market payloads are included.
