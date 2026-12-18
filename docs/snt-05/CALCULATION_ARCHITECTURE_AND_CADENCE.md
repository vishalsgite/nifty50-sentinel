# Calculation cadence and ownership

| Work | Trigger and lifecycle |
| --- | --- |
| Facts | Authenticated, bounded fixture upload. Deterministic replay and per-series SQL serialization. Audit and witness are durable. |
| Fundamental calculations | Explicit bounded market and knowledge cut. `FinancialMath.prepare` reconstructs a finite statement slice and produces immutable fundamental results and provenance. |
| Price-sensitive valuations | `Prepared.evaluate` reuses the snapshot over repricing at the same logical cut, validating price freshness at each call. Operator requests build the necessary cut from owned evidence. |
| Corrections | Source and calculation predecessor chains, strict witnesses and bounded operator repair. Rebuild is reproducible from SQL facts; persistent scheduling, invalidation from previously missing inputs and automatic cadence remain open. |

No fetch is performed by the financial path. Reference, actions and quote inputs are assembled from Sentinel-owned state. The synchronous fixture API bounds concurrent work through a semaphore (defaults to two permits) and rejects overload with 429. There is no acquisition-thread handoff or per-scalar write. The preparation benchmark reused denominator state without a global cache. A scheduled operational cache or worker pipeline requires independent workload qualification.
