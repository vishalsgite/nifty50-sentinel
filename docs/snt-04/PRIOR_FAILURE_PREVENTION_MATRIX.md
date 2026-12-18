# Prior failure prevention

| Retained platform observation | Sentinel prevention or remaining gate |
| --- | --- |
| Same-second fields misclassified as duplicates, out-of-order snapshots | Read the witnessed live journal with exchange clock, receipt order and sequence. Maintain immutable source revision IDs. |
| Incorrect OHLC, incomplete cumulative volume and stale enclosing rolls | Use versioned candles and qualified volume separately. Reset gaps, keep vendor and snapshot bases independent. Maintain linked correction cuts. |
| Early acknowledgements and replay duplicates | The technical path writes SQL independently of direct Kafka sends and publishes a later knowledge witness. Replay binds the same revision. |
| Missing causal lineage or predecessor, stale inputs | Strict source knowledge and market bounds, stable revision linkage and full warmth/coverage reasons. |
| Full certification scans and accumulated state | Bounded calendar dates, limited queries, fixed state and indexed cut/impact reads. |
| Deadlock, interrupted connections and lost broker persistence | Retain SNT-02R and SNT-03 isolated fault evidence for their exercised scopes. Confirm more calculation-path faults before promotion. |
| Calculation latency reported as visibility and host load scheduling misses | Keep the all-50 math timing population separate from SQL and complete delivery. No shared-host load or availability qualification inferred. |

[Prior Sentinel evidence](../snt-02r/VERIFICATION.md) · [S1 status](https://github.com/vishal-gite/market-data-service/blob/main/docs/01-overview/IMPLEMENTATION_STATUS.md) · [QFAE recovery evidence](https://github.com/vishal-gite/market-analytics-service/blob/main/docs/11-roadmap/NIFTY_F4_F4R_QUALIFICATION.md)
