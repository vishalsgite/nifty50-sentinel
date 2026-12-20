# Packaged verification and measured costs

The sealed Java 21 Spring Boot jar ran against a dedicated PostgreSQL 16 database and a warm CPython 3.12.10 child with NumPy 2.2.6. All 24 Flyway migrations applied. The verified historical evidence covers 42 files and 12 restored model registrations. The final source passed 138 Java and 84 Python tests.

| Qualification cohort | Scheduled | Issued | Withheld |
| --- | ---: | ---: | ---: |
| Fresh complete company cut, nine horizons | 450 | 450 | 0 |
| Fresh complete index cut, nine horizons | 9 | 9 | 0 |
| Fresh partial company cut, nine horizons | 450 | 441 | 9 |
| Fresh partial index cut, nine horizons | 9 | 0 | 9 |

The partial case combines a missing heavyweight price, unavailable index history and expired order-book evidence. A separate partial case retained seven direct index alternatives while withholding the selected hybrid. Across the fresh cuts, supplemental partial cut, explicit historical replay and interrupted replay requests, the database held 24 unique jobs and 1,224 obligations. The retained states reconciled to 1,102 issued, 20 withheld, 51 in the exhausted job and 51 in the job withdrawn before persistence. No unexplained obligations remained. The harness separately tested withdrawal on authorized reads after issuance.

The reference comparison re-executed corrected research inference on identical qualified inputs. It matched the packaged outputs. Independent empirical CDF and expectation checks covered 891 company distributions and 90 index laws, including diagnostics. Worst absolute error was 6.89e-16 INR per share and 2.14e-14 index points for the corresponding expectation checks. Worst absolute index variance error was 1.82e-12 squared points. This is below the original 1e-8 point floor. The proof included supervised worker replacement, database loss during a lease, rejected stale lease writes, committed-result recovery without numerical re-execution, authority revocation during inference, replay identification and independent outcome revision.

| Cost | Observed |
| --- | --- |
| Offline private input installation build | 4.82 s, one sample including Java compilation, fixture generation, verified research restoration and sealing |
| Catalog validation and input identity assembly | 38.3 ms, one startup in the recovered app |
| Cold Python artifact loads | 178.3 and 447.4 ms, two samples after initial app restart |
| Warm Python numerical execution per full all-50 horizon | Median 17.4 ms and maximum 82.2 ms, nine samples |
| Full all-50 horizon read visibility | Median 283.8 ms and maximum 393.2 ms, nine sequential reads including HTTP and polling. Earlier fault recovery is accounted independently |
| Java validation | Maximum 6.0 ms across 25 replies |
| PostgreSQL persistence | Maximum 49.9 ms across 24 attempted writes |
| Queue age | Maximum 11.07 s across 25 attempts including forced interruption and lease recovery |
| JVM at a post-work snapshot | 263 MiB working set, 305 MiB peak and 32.30 CPU seconds |
| Active Python interpreter at the same snapshot | 40 MiB working set, 64 MiB peak and 0.41 CPU seconds. Earlier interpreter resources exited and are outside this snapshot |

The nine-horizon schedule was exercised on one complete fresh decision cut with sequential submissions and bounded concurrency fault probes. These timings do not qualify simultaneous nine-horizon p99 or enterprise capacity. Operational live inputs, 250 ms acquisition, 150 ms analytical freshness and SNT-00 serving budgets require their original load and acceptance conditions. [Packaged aggregate](evidence/qualification.json) ? [Checksums](evidence/SHA256SUMS) ? [Prior attempts](QUALIFICATION_ATTEMPTS.md)
