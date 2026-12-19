# Pinned upstream revisions

These are the exact Git objects used in the SNT-00 research baseline. A later upstream revision requires a new compatibility review before it replaces a pin. The [reuse matrix](../snt-00/EXISTING_PLATFORM_REUSE_MATRIX.md) records relevant paths, verified patterns and Sentinel-specific checks.

| Repository | Baseline purpose | Revision and evidence boundary |
| --- | --- | --- |
| `vishal-gite/broker-session-service` (BSS) | Tested application | [262ff301cb42f79fbd3e12494f56ce6cd3cbd65c](https://github.com/vishal-gite/broker-session-service/commit/262ff301cb42f79fbd3e12494f56ce6cd3cbd65c) |
| `vishal-gite/broker-session-service` (BSS) | Published consumer contract and verification baseline | [733ce7aa1c9ecae5ec52817a330ecb3b038abc42](https://github.com/vishal-gite/broker-session-service/commit/733ce7aa1c9ecae5ec52817a330ecb3b038abc42) |
| `vishal-gite/market-data-service` (S1, MBDC) | Merged main reference and release closure | [e0f561c65b5d952fd34f9f9aee60a17399172860](https://github.com/vishal-gite/market-data-service/commit/e0f561c65b5d952fd34f9f9aee60a17399172860) |
| `vishal-gite/market-data-service` (S1, MBDC) | Tested BSS-integrated application | [c8bdbbdc230139776f937e9f690af272dd237f43](https://github.com/vishal-gite/market-data-service/commit/c8bdbbdc230139776f937e9f690af272dd237f43) |
| `vishal-gite/market-analytics-service` (S2, QFAE) | Previously qualified reference and published F.4/F.4R evidence | [35d097dd9b412c791f2fcdb88acaa2399008f316](https://github.com/vishal-gite/market-analytics-service/commit/35d097dd9b412c791f2fcdb88acaa2399008f316) |
| `vishal-gite/global-market-intelligence-engine` (GMIE) | SNT-00 reviewed main and Phase 4.4A-R.3 code and contracts | [06a498ffc26ff93a6edbe96d84d56aad005d46cc](https://github.com/vishal-gite/global-market-intelligence-engine/commit/06a498ffc26ff93a6edbe96d84d56aad005d46cc) |

The S1 and S2 live F.4/F.4R report pins the applications to S1 `33bbd4493dadce7a086b0ba0f434ddaa2f1fbb2a` and QFAE `a7da50b966617ca1348260f058b0a0fe3d34793d`. GMIE's prior R.2 evidence is pinned to `1ffeac81bded9270e5c95ef522f06e7eeeab73b7`. These prior execution populations retain their original scope. [F.4/F.4R evidence](https://github.com/vishal-gite/market-analytics-service/blob/35d097dd9b412c791f2fcdb88acaa2399008f316/docs/11-roadmap/NIFTY_F4_F4R_QUALIFICATION.md) · [GMIE R.2 evidence](https://github.com/vishal-gite/global-market-intelligence-engine/blob/1ffeac81bded9270e5c95ef522f06e7eeeab73b7/docs/status/phase-4.4a-r.2.md).

## Veryathis development checkouts

- [BSS](https://github.com/vishalsgite/broker-session-service) at `C:\Users\vshls\Veryathis\broker-session-service`.
- [MBDC](https://github.com/vishalsgite/Market-Broker-Data-Cluster) at `C:\Users\vshls\Veryathis\Market-Broker-Data-Cluster`.
- [QFAE](https://github.com/vishalsgite/Quantitative-Financial-Analytics-Engine) at `C:\Users\vshls\Veryathis\Quantitative-Financial-Analytics-Engine`.
- [GMIE](https://github.com/vishalsgite/global-market-intelligence-engine) at `C:\Users\vshls\Veryathis\global-market-intelligence-engine`.
