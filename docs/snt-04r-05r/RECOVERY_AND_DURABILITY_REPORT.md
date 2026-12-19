# Recovery and durability report

## Retained infrastructure

Docker Engine and client 29.9.3 responded. Initial inventory found the retained intelligence PostgreSQL and SNT-03 PostgreSQL/Kafka fixtures stopped at their earlier recorded shutdowns. The v2 intelligence and SNT-03 PostgreSQL startup logs reported clean prior shutdown checkpoints. The earlier intelligence attempt had exited with code 1 and was inventoried separately. The retained PostgreSQL instances used their existing container storage. The SNT-03 Kafka broker used its existing anonymous data volume. No shared incumbent services were started.

Read-only SQL inspection found the retained year fixture with 31,750 history revisions and 300 observations. In the retained intelligence fixture, two financial schemas each contained 51 filings, 202 facts and 53 audit rows. Three technical schemas each retained two calculation revisions. All five of those schemas had zero calculation revisions pending witness. The retained Kafka overlap topic end offset was 337. The separately checked population of 300 read-committed observation headers matched the 300 acknowledged SQL identities exactly.

## Fresh isolated fixtures

The later idle restart of the disposable PostgreSQL and Kafka dependencies matched 39 PostgreSQL relation summaries with counts or row digests and unchanged data-topic end offsets for 84 Kafka partitions. This check is scoped to the fixture checkpoint after the traffic and fault runs. [Machine regression and recovery evidence](evidence/regression-and-recovery.json)

TimescaleDB 2.31.0 and Kafka 3.9.0 ran in a fresh named namespace with loopback-published ports. The packaged database applied V1–V8 in owned test schemas. Earlier portable PostgreSQL 17.0 crash verification is preserved separately in the [original report](../project/SNT_04_05_RECOVERY.md).

The packaged hard-stop drill committed one work obligation before dispatch, then killed the child process after it persisted a calculation and before work acknowledgement. The lease was still held and the new calculation had no witness. After restart, the lease expired and the same job was replayed. The final state contained one witnessed calculation revision and zero outstanding work rows. This is a process failure with the database left running.

The operational qualification also exercised explicit graceful application shutdown and the separate sealed acquisition regression verified replay of an accepted SQL observation across application startup before Kafka publication. A separate history drill reproduced SQLSTATE 40P01 and a terminated database connection during a historical commit, then verified the exact durable historical checkpoint. The compound PostgreSQL and Kafka pause test preserved 10 observations, reconciled all 10 Kafka identities, automatically produced 30 technical results and drained calculation work.

| Remaining recovery population | Open boundary |
| --- | --- |
| Calculation-worker deadlock and in-flight calculation connection termination | The historical worker deadlock and SQL connection drill, packaged calculation hard stop and combined dependency pause were exercised. A forced database deadlock inside the calculation transaction remains separate. |
| Crash semantics for Kafka and PostgreSQL together | The retained pair had clean prior checkpoints. That inspection cannot establish physical-host power-loss durability for a populated operational workload. |
| Corrections outside the bounded replay population | Larger cross-session, reference-revision and source-expiry populations need durable traversal and reconciliation. |
| Pending future buckets | Expected open-window jobs may remain if the run stops before their calendar bucket close. These must remain distinct from lost or failed ready work. |

[Operational qualification](OPERATIONAL_PIPELINE_QUALIFICATION.md) · [Technical acceptance](SNT_04R_ACCEPTANCE_MATRIX.md) · [Financial acceptance](SNT_05R_ACCEPTANCE_MATRIX.md)
