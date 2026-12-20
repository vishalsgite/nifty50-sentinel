# Packaged qualification and SNT-11B handoff

**Synthetic end-to-end prospective functionality verified.** One sealed source application automatically issued two consecutive all-50 and all-nine cuts from its acquisition journal. The test held the second cut's initial result commits and terminated both warm inference workers. They recovered the two outstanding jobs using the original cut and job identifiers. The subsequent incomplete cut preserved the late quote as durable market evidence while excluding it from the already frozen decision. [Sanitized evidence](evidence/prospective-qualification.json) ? [SHA-256 manifest](evidence/SHA256SUMS)

| Scenario | Packaged result |
| --- | --- |
| A. Consecutive complete cuts | 900 company and 18 index forecasts issued. All 918 obligations were accounted for, with 18 independently witnessed Lane C envelopes |
| B. Late company input | One missing decision anchor produced nine company withholdings. The six index selections with a qualified direct estimate issued. The registered M1, M3 and M60 hybrid selections withheld. The other 441 company forecasts issued |
| C. Source withdrawal | A qualified quote used by all three cuts was withdrawn. All three grants closed. The 27 immutable forecast results retained their original digests. The resumed outbox delivered 27 linked invalidations to independent custody |
| D. Recovery | Two warm workers were terminated after the second cut committed, before SQL forecast visibility. Exactly two jobs recovered on their second attempts. Publisher and consumer restart preserved the separate recipient route, SQL state, Kafka offsets and original forecast IDs |
| E. Future mutations | A later quote was acquired and acknowledged. The already committed input and forecast digests stayed identical. No outcome evidence existed in the run |
| Independent mathematics | 21,501 comparisons covered source clocks, roster and weights, seven-position alignment, technical and peer inputs, company contributions, forecast laws and selected index arithmetic. Maximum observed discrepancy 1.51e-11, with absolute tolerance 1e-8 and relative tolerance 1e-10 for value reconciliation |
| Exact custody | All 1,751 offered market identities reconciled between SQL and independent read-committed Kafka. Across 1,377 forecast obligations, 1,341 companies and 24 index forecasts issued, with nine company and three index withholdings. The consumer retained 27 forecast and 27 invalidation envelopes. The authorized consumer deduplicated one invalidation redelivery. The wrong-key consumer rejected 55 Kafka offsets and retained zero records |
| Retained compatibility | 145 Java regressions, 16 isolated PostgreSQL tests and 84 Python regressions passed. All 48 pre-existing evidence digests and 12 protected registrations were checked. Flyway applied V28 additively |

The source fixture stopped after observing durable grant revocation. Some invalidations had already crossed Kafka. The recovery step resumed the same sealed package and existing route without acquisition and finished the backlog. The reproduction runner now performs that restart when the independent consumer has outstanding invalidations. No forecast body was regenerated to complete custody.

## Scope of performance evidence

The 149 admitted current cash quotes reached their durable witness in 50.106?54.901 ms from source time and 49.060?54.212 ms from receipt. Three independent index anchor witnesses took 14.186?18.394 ms from source time. The observed decision-to-assembly range was 458.733?714.829 ms, including the scheduler wait. First-cut independent recipient visibility was 1.675?2.736 seconds. The interrupted second cut took up to 16.288 seconds to reach the recipient. Every delivered forecast arrived before its target. All jobs and outbox obligations drained. This was one bounded workload with a named failure, so it provides no representative p99 or full-session qualification.

The package process sampled 118,440,992 bytes of Java heap and 78,093 ms of process CPU. PostgreSQL retained 819,200 bytes for frozen input storage and 1,204,224 bytes for forecast job storage in the isolated run. These are stage and resource observations of the local package and fixture. The earlier 469.2 ms combined p99 at 250 observations per second remains a measured failure against the 250 ms acquisition gate.

## Release gates

| Disposition | Result |
| --- | --- |
| Isolated prospective source-to-recipient correctness | Verified for the supported MARKET_ONLY synthetic protocol, with the two complete cuts, partial cut, worker interruption and durable outbox restart above |
| Predictive qualification | Open. The phase reused frozen fitted parameters and did not promote the historical model or score future outcomes |
| Financial and intelligence model profiles | Open for predictive use. Existing factual context, source lineage and withholding remain separate from model inputs |
| Real data and actual integrations | Open. Entitled cash and independent index data, real-market sampling and calendars, source and recipient rights, and adoption in the actual Feature Engineering service require independent qualification |
| Live operations and production capacity | Open. The original performance, full-session, operational and failure-domain thresholds still apply |
| SNT-11B | Remains gated by the independent live-entry checklist, positive owner authorization and qualified sources, deployment and transport. See [the live-entry checklist](../snt-11a/INSTALLER_AND_SNT11B_ENTRY.md) |

[Architecture and registered feature crosswalk](README.md) ? [Reproduction](REPRODUCTION.md)
