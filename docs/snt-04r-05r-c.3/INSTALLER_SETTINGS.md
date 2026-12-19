# Installer settings

| Setting | Default | Validation and scope |
| --- | --- | --- |
| sentinel.calculations.incremental-live | true | Takes effect only with the independently gated automatic technical fixture. A controlled restart applies changes. |
| sentinel.financial.prepared-entries | 128 | 0 to 256 process-local entries. Zero bypasses reuse. Entries above 512 selected financial facts are evaluated without caching. |
| sentinel.technical.benchmark-source | empty | An explicitly configured synthetic source identifier is required for benchmark intake. |
| sentinel.technical.benchmark-authority | empty | UUID required with an enabled synthetic benchmark source. The existing benchmark fixture rights and calendar pin govern admission. |

Apply V15 through V19 to the owned schema with normal migration controls. V16 adds a per-series candle generation, one bounded checkpoint per listing and resolution, and indexed prefix reconciliation. V15 and V19 extend analytical recovery and source evidence. State reads use the existing bounded JDBC pool, and the dispatcher retains the C.2 separate execution lanes. Observe the checkpoint hit, initialization, rebuild, age, load and suffix counters, and the financial selection, hit, miss, invalidation and repricing timers. Keep automatic provider activation under the existing controls.
