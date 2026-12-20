# Missed scheduled decisions

Before implementation, a read-only query against the retained V28 synthetic database examined the configured minutes 32, 33 and 34. Minute 32 had one frozen input and nine visible jobs. Minute 33 had one frozen input and nine jobs whose results were still invisible at inspection. Minute 34 had passed its 30-second freeze deadline with zero cuts, jobs or durable decision dispositions. The scheduler only persisted work after a successful assembly. The existing grant and job lifecycle could reconcile the first two slots and had no record of the third.

## V29 decision accounting

The default-disabled prospective profile enrolls its eligible future slots at startup in PostgreSQL. A slot binds the installed model, approval and schedule digest, calendar, session, decision time, and registered horizons. Coverage is 50 companies and one independent index. Enrollment and terminal identity are idempotent by model and decision. Each row remains separate from the inference and recipient lifecycles.

| Disposition | Meaning |
| --- | --- |
| SCHEDULED | Enrolled and awaiting decision, retry or reconciliation |
| FROZEN | The immutable input and all configured horizon jobs committed with this disposition in the same transaction |
| AUTHORITY_UNAVAILABLE | Assembly was blocked by an authority or edition check, or the approval expired during the freeze window |
| SOURCE_UNAVAILABLE | A qualified source read timed out |
| QUEUE_UNAVAILABLE | The existing forecast admission queue rejected the cut |
| RUNTIME_UNAVAILABLE | A runtime or storage failure interrupted an attempt, or the in-progress attempt lost its scheduler |
| WITHHELD | Assembly failed with a different registered input or eligibility restriction |
| MISSED_DEADLINE | The freeze window passed without a recorded attempt |

The scheduler only claims attempts from 125 ms after the decision through the existing 20-second attempt window and freezes within the existing 30-second deadline. Retries use the same knowledge cut. A SQL attempt fence prevents a stale scheduler from finalizing another attempt. The database clock records actual attempt and finalization times. Reconciliation processes at most 64 due rows at a time and recovers enrolled slots across interruptions. A missed slot covers its cohort explicitly without creating fictional subjects or forecasts. Any later legitimate forecast belongs to its own decision. Existing job, authority, target-deadline and Lane C behaviors still govern a frozen cut.

Activation starts when the approved schedule is committed before its first slot. Existing rows survive later startup, including starts after their deadlines. Accounts have no retrospective entries for V28, sessions outside the authorized schedule, or time before the initial SQL enrollment. A first-ever activation requires database availability to enroll the schedule. This leaves startup and outage-after-enrollment semantics separately observable.

## Focused qualification

| Scenario | Verified result |
| --- | --- |
| Complete decision | Two complete operational cuts issued 900 company forecasts and 18 index forecasts. The incomplete third cut accounted for all 459 obligations, with nine company and three index withholdings |
| Failed assembly | The sealed package recorded AUTHORITY_UNAVAILABLE for two real assembly failures with no eligible reference edition. The PostgreSQL regression separately persisted SOURCE_UNAVAILABLE after an injected read failure |
| Database interruption | The PostgreSQL database was stopped over the next decision window while the JVM remained up. The pre-enrolled slot became MISSED_DEADLINE after recovery, with no cut or jobs |
| Scheduler restart and continuation | The isolated PostgreSQL regression re-opened the scheduling context after an interrupted slot and froze the next eligible slot. The package outage run also attempted the next slot using its own decision time |
| Duplicate execution | Repeated enrollment and concurrent freeze attempts left one winning cut and nine horizon jobs. Terminal mutation was rejected |
| Withholding and downstream contract | The repeated sealed source-to-recipient trial reconciled all 1,751 source observations, 1,377 forecast obligations and 54 custodied envelopes. Two jobs recovered after worker termination. Withdrawal and future-observation invariance passed |
| Regression and prior evidence | 145 Java, 17 isolated PostgreSQL and 84 Python tests passed. All 111 prior manifest entries and 12 sealed registrations verified |

The complete trial independently compared 21,501 values. Maximum absolute discrepancy was 1.50955e-11, using 1e-8 absolute and 1e-10 relative tolerance. The outage trial accounted for three non-frozen slots covering 1,377 scheduled obligations without any forecast jobs. See [aggregate evidence](evidence/closure.json) and [reproduction](REPRODUCTION.md).
