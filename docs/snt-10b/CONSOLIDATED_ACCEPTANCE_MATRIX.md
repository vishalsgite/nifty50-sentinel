# SNT-10B acceptance

**SNT-10A-R CORRECTNESS FINDINGS CLOSED ? SNT-10B BROKER-FREE DOWNSTREAM CONTRACT AND PUBLICATION VERIFIED ? READY FOR INDEPENDENT REVIEW**

| Check | Disposition and evidence |
| --- | --- |
| F-01, F-02 and F-03 | PASS. Actual baseline accepted each mutation. Corrected packaged publication rejected all three with zero result rows or witnesses. [Reproduction](INDEPENDENT_FINDINGS.md) |
| Exact numerical parity | PASS. All 50 companies and nine index horizons on a fresh complete cut matched the registered worker and consumer payload |
| Durable publication and recovery | PASS. Atomic visibility and initial outbox obligation, bounded claims, publisher restart, Kafka interruption, PostgreSQL restart and duplicate recovery |
| Authority lifecycle | PASS. Source/model revocation, queued grant expiry and model supersession produced payload-free invalidations. Historical replay stayed separate |
| Independent consumer | PASS for the reference implementation. Read-committed observation, durable deduplication, wrong recipient refusal, restart and reverse-order replay. Production Feature Engineering requires its own approved adapter |
| Outcome and explainability | PASS for the private fixture contract. Independent outcome revisions and authenticated company, sector and index projections. Actual outcome values, historical prices and enrichment remain unavailable where source evidence is absent |
| Temporal join and shared sources | PASS for isolated A+B+C examples, decision and knowledge timing and duplicate lineage. Empirical uplift and future out-of-fold evidence remain open |
| Population reconciliation | PASS. 459 issued on the complete cut, 663 total primary-run forecast obligations and 27 unique independently witnessed events. No unexplained gaps |
| Packaging and regression | PASS. 141 Java and 84 Python tests, V25, all 43 historical evidence files and all 12 sealed registrations |
| Production authorization and capacity | Open. The isolated transport used a plaintext loopback Kafka listener with encrypted payloads. Representative p99, release authentication and access controls, live intake and analytical freshness require further qualification |
| Real predictive effectiveness | Open. Market-only synthetic scope. Financial and GMIE profiles require compatible training and calibration |

[Qualification and timings](QUALIFICATION_AND_TIMING.md) ? [Reproduction](REPRODUCTION.md) ? [Event contract](EVENT_AND_AUTHORITY_CONTRACT.md) ? [Feature Engineering boundary](LANE_C_COMPATIBILITY.md) ? [Installer and SNT-11A handoff](INSTALLER_AND_HANDOFF.md)
