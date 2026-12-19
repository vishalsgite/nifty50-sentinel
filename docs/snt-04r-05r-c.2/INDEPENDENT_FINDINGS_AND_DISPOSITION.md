# Independent findings and disposition

The reviewed source is `754eda130cc86d75d912e04f681c6c49a13d101c`. The sealed candidate and capacity harness were taken from `c3fed7b9d34c56c17ad7625e98d472092dd540bc`. The SNT-00 research tree and Flyway V1–V13 match the reviewed revision. Both local copies of the 29-page quantitative specification match the recorded SHA-256 `0ad46e829a99b3047ec22158a9066052a430ebac12e95a1f72c7ef934501f2d9`.

| Finding | Reproduction and disposition |
| --- | --- |
| Source discovery waits behind heavy work | Confirmed in baseline `CalculationDispatch.poll`. `CalculationClosureIT.sourceAndFreshLanesProgressWhileAHistoryHandlerIsBlocked` held a real HISTORY claim and independently witnessed a market source after the handler entered. The fresh LIVE handler missed the test deadline in the baseline and completed before release on the candidate. |
| Same-source dirty-range expansion loses the previous outcome | Confirmed in V12 `calculation_work_transition`. `historicalWindowsRetainTheEarliestDirtyCutWhenTheirEndCoalesces` claims the first generation, adds an earlier dirty window and keeps the same source ID. The old generation was absent from the outcome ledger. V14 archives it as `SUPERSEDED`. |
| A replacement grant can publish an earlier unwitnessed result | Confirmed in baseline `CalculationLedger.witness`. An active grant with the same lane name witnessed one result persisted under the deleted grant. The candidate requires an exact grant instance and recomputes with a new freeze. The test verifies the new successor and the retained suppressed revision. |
| The C.1 acquisition-only failure is stable on the same fixture topology | The prior 1,127.79 ms result and transport failure remain evidence. The unchanged sealed build did not reproduce either in this controlled repeat. It reached 138.55 ms p99 at sustained 250/sec, with zero rejected or missing. |
| Slow arithmetic explains the prior all-50 lag | The previous coherent fixture measured 1.68 ms mean arithmetic against 96.79 ms candle reconstruction, 83.80 ms assembly and 108.50 ms publication. The isolation test verifies the scheduling failure. Stage totals and matched workload results leave storage, JVM and shared pool contention open as interacting causes. |

[Original failed acquisition and decision-cut evidence](../snt-04r-05r-c.1/OPERATIONAL_FRESHNESS.md) · [Lifecycle and performance aggregates](evidence/results.json)
