# Analytical freshness qualification

The earlier 159.42681-second figure was the descriptive tail of five completed cohorts in a 150-second run. The workload sent observations whose event timestamps were shifted 920 seconds into the past. Its query grouped populated calculation rows by market cutoff and variant, then subtracted the first frozen input cutoff from the last successful witness. The sample pooled completed cohorts and had no independent denominator for missing or late cohort obligations. It mixed calculation availability, scheduling across the offered population and accumulation of compatible results. The 920 seconds were excluded from receipt-to-SQL/Kafka timings and cannot be subtracted from the cohort figure to obtain live decision latency.

The current coherent fixture uses the same sealed application with binary FULL frames, a synthetic qualified calendar and all 50 effective listings. It identifies one market cutoff before generating any of its 50 packets, emits just before that real clock boundary, and reads the persisted result set at one later knowledge cut. It independently checks the exact SQL and read-committed Kafka identities, the expected listing population, numeric eligibility for the open-return field, terminal work, and an authenticated explanation. The result measures one coherent fixture cohort, not an all-50 forecast or a robust cohort percentile.

The outcome ledger records source witness, generation visibility and first claim time. That separates source-to-obligation latency from a claim waiting beyond the scheduled market cutoff. The sealed technical path also times candle rebuild, input assembly, arithmetic and result publication through Micrometer. The end-to-end witness is distinct from all component measurements. Unfinished obligations count against the expected population. A 150 ms cut-to-witness diagnostic is reported separately from the SNT-00 incremental feature-stage and immutable-vector budgets.

The matched acquisition trials retain the previous synthetic 920-second event offset to preserve comparability with the earlier throughput harness. In these trials the application is loaded from the sealed JAR, and the driver supplies the existing synthetic transport, broker authorization and independent Kafka observer. Analytical freshness uses the separate current-boundary fixture above. No measured scalar stage is treated as a downstream inference or serving result.

[Original timing budgets](../snt-00/PERFORMANCE_AND_CAPACITY_PLAN.md) ? [Prior matched and stage evidence](../snt-04r-05r-c/PERFORMANCE_ROOT_CAUSE_AND_REMEDIATION.md)


## First current-cut measurement

The first coherent attempt independently reconciled 50 SQL and 50 Kafka observations, 50 minute witnesses and 50 archived logical completions. All 50 results appeared after the 150 ms diagnostic boundary. The last witness arrived **23.036 seconds** after the market cut. The maximum queue wait after the obligation became due was **22.674 seconds**. Technical arithmetic averaged **0.413 ms** across 149 recorded invocations. The largest frozen-input-to-witness interval was **302.58 ms**. The authenticated explanation returned HTTP 200 in 125.05 ms for its one sampled listing.

The test failed its initial numerical assertion. It supplied only the final bar in a 15-minute session prefix and incorrectly expected 50 numeric open returns. Sentinel withheld all 50 open returns with WARMUP. A separate read of the retained fixture confirmed that all 50 book spreads matched INR 0.20 within the established absolute tolerance. The measurements retain the original failed assertion. The follow-up checks the independently specified book spread and the expected opening-prefix withholding. The scheduler change prioritizes minute work among equally ready rows for the same cut while keeping older available work ahead of newer work.

[Initial coherent decision evidence](evidence/initial-decision-cut.json)

## Final coherent cut after scheduling change

| Measurement | First cut | Final cut |
| --- | ---: | ---: |
| Expected and witnessed constituent results | 50 / 50 | 50 / 50 |
| Incomplete or terminal results | 0 | 0 |
| Results after the 150 ms cut-to-witness diagnostic | 50 | 50 |
| Market cutoff to complete 50-company witness | 23.036 s | 24.104 s |
| Longest due-to-claim wait | 22.674 s | 23.987 s |
| Longest source delivery to SQL witness | 572.06 ms | 1,262.86 ms |
| Longest source delivery to Kafka observer | 841.89 ms | 1,597.10 ms |
| Longest obligation creation from SQL source witness | 173.31 ms | 375.83 ms |
| Longest claim to frozen input cut | 160.68 ms | 1,124.72 ms |
| Longest frozen input cut to result witness | 302.58 ms | 1,495.72 ms |
| Authenticated explanation, one sampled lookup | 125.05 ms | 363.55 ms |

The final cut had 50 numeric book spreads inside tolerance, 50 explicit open-return WARMUP outcomes, 50 archived work completions and exact equality between the 50 accepted SQL identities and the independent Kafka observer. The first run recorded 149 technical assembly invocations and the minute-priority run recorded 52 before the sample ended. Per-invocation times and resource pressure varied. Final means were 96.79 ms for candle rebuild, 83.80 ms for assembly, 1.68 ms for arithmetic and 108.50 ms for result publication. The priority change did not improve the measured end-to-end tail. Queue waiting was still the largest observed boundary.

The earlier 159-second cohort result was not reproduced by either current-boundary fixture. The two coherent cuts are separate diagnostic observations. They identify a material queue delay even without a synthetic historical event lag, but provide too few cohort samples for a general cohort p99 estimate or a production freshness determination. The SNT-00 full-cut timing budget remains unqualified.

[Final cut and correction evidence](evidence/decision-and-correction.json)

## Initial matched diagnostic and harness calibration

The first acquisition-only 250/sec control scheduled 23,750. It reported 18,075 accepted, 1,506 duplicates, 2,852 rejected and 1,317 missing. The rejected receipts consisted of 2,783 FENCED and 69 NOT_DISPATCHED. Combined SQL/Kafka p99 for the measured accepted subset was 5,053.80 ms. The comparison arm completed its scheduled population at that rate and showed 924.96 ms p99. That comparison cannot separate analytical contention from the control failure.

The fixture associated each offered timestamp with a global frame ordinal, but a gateway transport attempt restarts its frame ordinals. After reconnect the source schedule lookup could pair a frame with an earlier attempt. The new harness records the actual transport epoch and ordinal inside the synchronous fixture ingress callback. It measures scheduled-to-emit and emit-to-ingress separately and preserves missing, rejected and accepted clock populations. Actual receipt and Kafka timestamps for accepted rows were independently available in the first run, but the accepted subset and the planned population attribution cannot qualify its failed control.

FENCED can be emitted by temporal authorization in the normalizer or by the durable owner fence in the journal. NOT_DISPATCHED is emitted by the normalizer when the token is outside the active dispatched set. The first control hit the 256-frame intake bound and recorded three failed queue offers. SQL transaction p99 was 1,073.39 ms and receive-to-normalization-start p99 was 7,001.47 ms for the logged populations. A subsequent host sample showed 75.97% aggregate CPU and 1,566 MiB free, while a preceding isolated test query observed a PostgreSQL sync wait. These samples establish contention during the qualification period. They do not identify a sole host, storage or application cause for the failures.

[Initial matched diagnostics](evidence/initial-matched-capacity-diagnostic.json)

## Targeted revision and read visibility

The sealed revision fixture reconciled the same 102 accepted SQL and read-committed Kafka identities, 150 initial technical cuts, 50 numerical book snapshots, 50 financial filings and 50 valuation subjects. It witnessed the synthetic earnings surprise before withdrawing its expectation. The three expected live timeframe successors were observed 16.065 seconds after delivery of the correction. The authenticated withdrawal and independent SQL invalidation check took 64.57 ms. Saturating the explanation semaphore returned HTTP 429. These are single packaged probes and provide no tail percentile for correction or withdrawal.

[Sealed decision, correction and withdrawal evidence](evidence/decision-and-correction.json)

## Reproduction of the final scoped run

In an authorized disposable SNT-02 loopback fixture, use the packaged harness recipe from the prior closure with `MarketCapacityIT`, modes `acquisition` and `technical-financial-history`, rates `250,500`, a 95-second sustained tier, an 8-second bounded burst and the same 920-second market-event offset. Use the C.1 transport-epoch harness revision. The full mode performs the same simultaneous eligible historical and financial fixture mutations each run. The current-boundary package test is `PackagedAcquisitionITCase#measuresOneCoherentCurrentAllFiftyDecisionCut`; it uses no historical event offset. The other packaged test, `calculatesFromPackagedAcquisitionAndFinancialIntake`, verifies correction, withdrawal and explanation behavior with the sealed app.

Read durable work aggregates after the driver has stopped. Run the read-only evidence query against the run's isolated database, passing the specific fixture schema as the `fixture_schema` psql variable. `events` counts recorded work generations, while `obligations` groups the logical work key. The disposition ledger can contain supersession and eventual completion for one obligation. For latency rows, queue time starts when the obligation becomes due and completion time ends at its durable outcome record. Samples include warmup and the burst and describe completed work only. Pending and terminal populations are tabulated separately.

[Prior packaged workload command](../snt-04r-05r-c/PERFORMANCE_ROOT_CAUSE_AND_REMEDIATION.md#reproduction) ? [Read-only aggregate query](evidence/aggregate-obligations.sql)

### Corrected acquisition control calibration

The repeated 250/sec control accounted for 23,750 offered packets, 21,924 accepted and 1,826 duplicates, with zero rejected or missing. Scheduled-to-emit p99 was 36.20 ms, and emit-to-ingress p99 was 0.028 ms. Receive-to-normalization-start p99 was 260.16 ms, compared with 0.93 ms for normalization itself. Receive-to-SQL p95 was 296.71 ms and p99 was 598.74 ms. Those boundaries exceeded the corresponding SNT-00 ingress and SQL budgets even before considering analytical work. The 1,127.79 ms independently witnessed combined p99 establishes a failure with a correctly attributed and reconciled source schedule.

## Corrected matched qualification

| Mode | Rate | Offered | Accepted | Duplicates | Rejected / missing | Combined p50 / p95 / p99 / max, ms |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Acquisition only | 250 | 23,750 | 21,924 | 1,826 | 0 / 0 | 211.55 / 611.52 / 1,127.79 / 1,649.98 |
| Acquisition only | 500 | 4,000 | 3,693 | 307 | 0 / 0 | 957.43 / 1,292.98 / 1,401.43 / 1,477.27 |
| Technical, financial and history | 250 | 23,750 | 21,924 | 1,826 | 0 / 0 | 214.30 / 442.76 / 644.10 / 890.63 |
| Technical, financial and history | 500 | 4,000 | 3,693 | 307 | 0 / 0 | 396.35 / 860.11 / 984.20 / 1,038.78 |

Both sustained arms were 95 seconds at an actual measured 250/sec. The 500/sec arms were bounded eight-second bursts. Across the four trials, 55,500 scheduled observations reconciled to 51,234 accepted identities and 4,266 planned duplicates. The independent read-committed Kafka observer missed zero accepted identities. The existing 250 ms p99 combined visibility gate failed in both sustained arms. Differences in host and database conditions prevent interpreting the lower full-analytics p99 as a performance benefit from enabling analytics. The full-analytics arm also exceeded the gate in the initial attempt, at 924.96 ms.

The original control database independently retained receipt dispositions across four distinct transport epochs. The SQL totals confirmed 2,783 FENCED and 69 NOT_DISPATCHED receipts. That verifies gateway disruption in the same failed control that exposed the frame-coordinate defect.

## Durable analytical obligations after the corrected run

| Lane | Completed work generations | Superseded work generations | Ready at post-run audit | Due-to-first-claim p99, ms | First-claim-to-outcome p99, ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| LIVE | 418 | 1,853 | 72 | 17,626.61 | 520.71 |
| PRICE | 702 | 707 | 31 | 22,251.12 | 261.71 |
| HISTORY | 68 | 0 | 12 | 15,676.69 | 543.03 |
| FINANCIAL | 52 | 0 | 0 | 21,075.47 | 25,944.76 |

The full-mode database held 25,717 durable market witnesses including 100 warmup observations. By the post-run audit, the LIVE reconciler had checked 7,730 and PRICE had checked 11,776. The 115 ready work rows omit obligations that had yet to be created from unchecked eligible sources. The market population reconciled; the analytical work did not drain completely. Archived latency samples include only completed work, so these percentiles cannot stand in for availability across all expected analytical obligations.

[Corrected matched performance](evidence/matched-capacity.json) ? [Durable obligation audit](evidence/matched-obligation-audit.json)
