# SNT-04 and SNT-05 power-loss recovery

## Recovered checkpoint

Before power loss, the clean installed Sentinel checkout contained the completed broker-free SNT-04 implementation at `f1bb0dfaa955d1a886c7130878c82cbcc21c2cd5` and the broker-free SNT-05 implementation at `afc368b5e1957b9a0087e668dc04986b68edb46f`. SNT-05 started from that local SNT-04 revision while SNT-04 qualification was partial. The GitHub default branch was at SNT-03 `752ef15b9c9219d879cdb9ef7067c03b1a0b7f34`. The first recovery turn ended during read-only discovery. Both committed trees and all ten published-format evidence files were recovered, with matching checksums. Git connectivity checks passed. No staged edits or untracked source files remained in either checkout at the recovery entry.

The earlier transcript recorded successful clean package and PostgreSQL test completions, a fast-forward of local `main` and a stop of the isolated qualification database container. It recorded a hold on external publication after the repository was found to be public. The owner authorized the public audience during this recovery. The original SNT-00 documents and applied Flyway V1?V7 were preserved byte for byte.

## Verified continuation

[Sanitized regression summary](../snt-05/evidence/resume-regression.json)

| Area | Result |
| --- | --- |
| Clean package | Java 21 and Maven clean verify passed 102 tests with zero failures or skips. Two new boundary regressions reproduced before their fixes. The technical capacity regression increased from one timeframe to four. |
| PostgreSQL | Both targeted integration tests passed on a new dedicated PostgreSQL 17.0 fixture. Each fresh schema applied V1?V7. Spring restart revalidated the migration history, retained the committed rows and witnessed pending work. The financial test used 50 concurrent filing submissions across four workers, exact replay and a linked partial restatement. |
| PostgreSQL immediate-stop recovery | A second dedicated PostgreSQL 17.0 fixture populated by the two targeted tests logged automatic recovery after an immediate stop. Two technical revisions, 51 filings, 202 fact revisions and 53 audit rows matched pre-stop digests. An independent committed marker survived and an open transaction that inserted another marker rolled back. [Crash verification](../snt-05/evidence/resume-postgres-crash.json) |
| SNT-04 Decimal | 6,990 numerical comparisons across 105 windows, 45 withholdings and maximum absolute error about 1.03e-11. Incremental and batch evaluation agree once a delayed input becomes visible. |
| SNT-04 all-50 | 511,750 bars across four independently generated interval workloads. The 1-minute workload still covers 21 full synthetic sessions and the daily workload covers 260 synthetic daily sessions. The timings measure only in-memory state updates and calculations. |
| SNT-05 Decimal | Expanded from 27 to 57 independently checked definitions. All 1,914 numeric comparisons and 936 withholding checks passed. Maximum absolute error was below 8.017e-33 at the fixed 1e-12 absolute tolerance. |
| SNT-05 all-50 | 600 statements across three fiscal years, 21,462 facts and eight repricing cuts. Prepared repricing across all 50 issuers measured 7.79 ms p50 and 22.33 ms p99. Timings cover in-memory computation and result enumeration. |

The Docker engine was unavailable during recovery. The original Docker PostgreSQL volume and Kafka logs could not be inspected after the power loss. The controlled immediate-stop test establishes PostgreSQL recovery for the populated isolated fixture. Application transaction interruption remains a separate test. Native Kafka fixture resolution also stopped before startup because broker runtime dependencies were missing from the offline Maven cache. No matched Kafka load, original-volume recovery or incumbent infrastructure change was performed.

## Phase dispositions

- **SNT-04 PARTIALLY VERIFIED ? SPECIFIC REMEDIATION REQUIRED.** The recovery closed the incremental knowledge-cutoff defect and expanded multi-timeframe evidence. Automatic repair orchestration, complete process and database fault coverage, accepted live candle inputs and qualified benchmark and official-close evidence remain open. [Acceptance](../snt-04/ACCEPTANCE_MATRIX.md) ? [Performance and workload](../snt-04/PERFORMANCE_AND_CAPACITY.md)
- **SNT-05 PARTIALLY VERIFIED ? SPECIFIC REMEDIATION REQUIRED.** The recovery closed the prepared-price witness boundary defect and expanded independent scoring. Automatic correction dispatch, more issuer and accounting templates, exhaustive definition oracles, and entitled filing evidence remain open. [Acceptance](../snt-05/ACCEPTANCE_MATRIX.md) ? [Independent verification](../snt-05/INDEPENDENT_NUMERICAL_AND_ACCOUNTING_VERIFICATION.md)

Matched acquisition, history, technical and financial workloads and the earlier 250 ms p99 combined-visibility target at 250 observations per second remain unqualified. Real broker and provider qualification require their existing prerequisites. SNT-06 awaits an independent combined review and explicit new-phase authorization. [SNT-06 entry](../snt-05/SNT_06_HANDOFF.md)
