# Performance and capacity

Two isolated runs measured different stages on the local Java 21 host. There is no SNT-05 production latency SLA. The independent SNT-02R combined SQL/Kafka visibility target at 250 observations/s remains 250 ms p99 and open.

| Stage | Population | Measurement |
| --- | --- | --- |
| Corpus preparation | 50 synthetic issuers, 3 fiscal years, 600 statements, 21,462 facts and varied financial sectors | p50 2.9996 ms, p95 7.9527 ms, p99 and max 48.8537 ms per issuer. |
| Prepared all-50 repricing plus result enumeration, in memory | 8 cuts, 400 issuer calculations, 103,200 scalar results | p50 8.9108 ms, p95/p99/max 26.002 ms. 4,535.3 issuer calculation sets/s across the observed cuts. |
| Fixture process resources | Preparation plus observed cuts | Process CPU 1,562.5 ms, highest sampled heap 63,275,616 bytes, GC time 14 ms. |
| SQL filing admission | 50 filings, four workers | 387 ms wall clock batch. Per document p50 20.5521 ms, p95 114.4183 ms, p99/max 116.0667 ms. |
| Recovery repeat of prepared repricing | Eight synchronized all-50 cuts | 7.79 ms p50 and 22.33 ms p99 including result enumeration. [Recovery measurements](evidence/resume-capacity.json) |
| PostgreSQL recovery and size | 51 filings, 202 fact revisions, 53 audit rows | Startup through pending witness 665 ms. Three financial relations and their indexes 499,712 bytes. |

Of the numerical outputs attempted for repricing, 40,616 were eligible and 62,584 had typed unavailable dispositions. There are eight repricing samples, so the upper percentiles coincide with the maximum. The full-year financial fixture is distinct from the 50-filing PostgreSQL qualification population. End-to-end acquisition/Kafka, full correction load, dynamic refresh query plans, valuation explanation latency, backlog, matched 50/100/250/burst and enabled/disabled contention remain open. [Capacity JSON](evidence/capacity.json) · [PostgreSQL JSON](evidence/postgres.json)
