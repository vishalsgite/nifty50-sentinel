# Matched concurrent performance

These synthetic trials use the same closed-loop FULL packet scheduling method, fixture cohort, retention and snapshots across the four modes. Each mode used its own fresh schema. The matched packets carried a 920-second synthetic source lag so completed candle obligations could compete with acquisition immediately. Receipt-to-durability latency excludes that deliberately inserted source lag. Analytical jobs overlapped successive trials where pending. They did not consume any real broker or provider data.

The 250/sec trials offered 18,750 observations over 75 seconds. The 50, 100, 500 and 1,000/sec tiers ran for eight seconds each where reached. A failed rate aborted the original sequence for its mode. The technical and financial 500 and 1,000/sec tiers were completed as a separate supplemental run from the later packaged artifact. The table retains failed trials.

| Mode | Rate | Offered | Accepted | Rejected | Missing | Independent SQL/Kafka p99, ms | Ready or future work at acquisition drain |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Acquisition | 50 | 400 | 370 | 0 | 0 | 275.65 | 0 |
| Acquisition | 100 | 800 | 739 | 0 | 0 | 721.82 | 0 |
| Acquisition | 250 | 18,750 | 17,308 | 0 | 0 | 601.60 | 0 |
| Acquisition | 500 | 4,000 | 3,693 | 0 | 0 | 647.89 | 0 |
| Acquisition | 1,000 | 8,000 | 7,385 | 0 | 0 | 2,686.00 | 0 |
| Acquisition + technical | 50 | 400 | 370 | 0 | 0 | 332.64 | 98 |
| Acquisition + technical | 100 | 800 | 739 | 0 | 0 | 408.80 | 92 |
| Acquisition + technical | 250 | 18,750 | 17,308 | 0 | 0 | 2,683.13 | 71 |
| Acquisition + technical | 500 | 4,000 | 3,693 | 0 | 0 | 1,198.16 | 90 |
| Acquisition + technical | 1,000 | 8,000 | 6,096 | 923 | 473 | 5,042.98 | 5 |
| Acquisition + technical and financial | 50 | 400 | 370 | 0 | 0 | 423.22 | 194 |
| Acquisition + technical and financial | 100 | 800 | 739 | 0 | 0 | 904.44 | 249 |
| Acquisition + technical and financial | 250 | 18,750 | 16,304 | 905 | 183 | 5,989.85 | 0 |
| Acquisition + technical, financial and history | 50 | 400 | 370 | 0 | 0 | 743.90 | 209 |
| Acquisition + technical, financial and history | 100 | 800 | 739 | 0 | 0 | 425.57 | 277 |
| Acquisition + technical, financial and history | 250 | 18,750 | 17,308 | 0 | 0 | 825.56 | 93 |
| Acquisition + technical, financial and history | 500 | 4,000 | 3,693 | 0 | 0 | 2,434.84 | 146 |
| Acquisition + technical, financial and history | 1,000 | 8,000 | 4,385 | 2,047 | 1,204 | 4,527.56 | 0 |

The 250 ms p99 target was missed in every sustained trial. Acquisition alone measured 307.39 ms p99 to SQL and 280.84 ms p99 from SQL to Kafka acknowledgement in the matched control. With technical analysis, these stage p99s were 1,596.52 ms and 1,235.48 ms. In the technical and financial run, offered-to-receipt p99 rose to 17,802.98 ms, and the run did not meet its delivered population. In the most concurrent run all 17,308 accepted identities reconciled at 250/sec, with 162 historical revisions present and 93 calculation jobs pending when the acquisition drain was sampled.

At 1,000/sec, the two failed technical modes recorded FENCED and NOT_DISPATCHED rejections. The technical and financial 250/sec failure recorded 892 FENCED and 13 NOT_DISPATCHED. The SQL and Kafka identity sets matched for the accepted populations. The offered populations did not reconcile in those failed runs. The individual stage percentiles describe different tails and cannot be added to infer a combined percentile. The evidence establishes contention and scheduling interruptions in this environment. It does not establish a specific production cause for every failure.

## Supplemental technical and financial trials

The 500 and 1,000/sec rows use the same lag and eight-second source schedule. The failed 1,000/sec trial persisted 2,795 FENCED and 96 NOT_DISPATCHED rejections. They began in a fresh schema after eligibility and replay follow-up changes, so their timing comparison has that additional revision boundary.

| Rate | Offered | Accepted | Rejected | Missing | Independent SQL/Kafka p99, ms |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 500 | 4,000 | 3,693 | 0 | 0 | 2,774.25 |
| 1,000 | 8,000 | 3,307 | 2,891 | 1,527 | 4,949.70 |

## Analytical stage samples

The database measurements pool retained rows across rates. The four or five complete all-50 cut populations are too small for a stable production p99. Analytical visibility is measured separately from SQL/Kafka and includes the durable witness. Later jobs may have finished after the acquisition counters were sampled.

| Mode | Stage | Samples | p50, ms | p95, ms | p99, ms | Max, ms |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Acquisition + technical | all50 technical after latest candle | 3 | 84.80 | 181.94 | 190.58 | 192.74 |
| Acquisition + technical | candle after latest sql witness | 859 | 1,654.85 | 14,064.81 | 23,802.23 | 27,955.24 |
| Acquisition + technical | technical after latest candle | 861 | 65.36 | 137.02 | 298.49 | 963.68 |
| Acquisition + technical | technical successor after latest candle | 613 | 63.15 | 127.00 | 296.43 | 963.68 |
| Acquisition + technical and financial | all50 technical after latest candle | 3 | 91.89 | 120.49 | 123.03 | 123.67 |
| Acquisition + technical and financial | all50 valuation after latest price witness | 3 | 20,036.75 | 22,447.18 | 22,661.44 | 22,715.00 |
| Acquisition + technical and financial | candle after latest sql witness | 638 | 545.94 | 9,380.46 | 13,131.52 | 14,857.14 |
| Acquisition + technical and financial | filing witness after receipt | 50 | 597.88 | 1,191.84 | 1,266.04 | 1,294.44 |
| Acquisition + technical and financial | technical after latest candle | 638 | 64.34 | 119.07 | 235.53 | 1,711.39 |
| Acquisition + technical and financial | technical successor after latest candle | 464 | 63.53 | 110.62 | 210.76 | 828.76 |
| Acquisition + technical and financial | valuation after price witness | 695 | 3,022.72 | 20,972.88 | 22,521.92 | 23,003.42 |
| Acquisition + technical, financial and history | all50 technical after latest candle | 4 | 83.63 | 120.33 | 124.51 | 125.55 |
| Acquisition + technical, financial and history | all50 valuation after latest price witness | 5 | 16,639.90 | 18,148.22 | 18,154.98 | 18,156.66 |
| Acquisition + technical, financial and history | candle after latest sql witness | 763 | 4,160.62 | 15,144.42 | 18,929.25 | 20,982.76 |
| Acquisition + technical, financial and history | filing witness after receipt | 55 | 540.82 | 1,803.57 | 3,154.62 | 3,965.38 |
| Acquisition + technical, financial and history | history result witness after acquisition | 231 | 36.34 | 93.29 | 180.72 | 332.63 |
| Acquisition + technical, financial and history | technical after latest candle | 763 | 68.86 | 134.29 | 207.38 | 382.59 |
| Acquisition + technical, financial and history | technical successor after latest candle | 513 | 68.46 | 116.29 | 179.59 | 382.59 |
| Acquisition + technical, financial and history | valuation after price witness | 856 | 3,022.97 | 18,837.05 | 20,311.25 | 20,878.67 |

The machine report retains received, admitted, retry, backlog, SQL and Kafka stage distributions, JVM CPU and heap, garbage collection and available storage counters. Per-operation SQL statement counts, cleanly separated cold and warm analytic profiles, and per-rate all-50 explanation latencies remain open. The Timescale parent relation growth metric does not include child chunk growth.

[Sanitized matched measurements and distributions](evidence/matched-capacity.json) ? [Recovery evidence](RECOVERY_AND_DURABILITY_REPORT.md)
