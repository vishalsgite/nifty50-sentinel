# Packaged all-50 qualification

The sealed Spring Boot package used owned loopback TimescaleDB/PostgreSQL, Kafka with a read-committed observer, a synthetic session authority and binary cash-equity packets. The final sealed run reconciled **102 exact SQL and Kafka observations**, observed **150 initial technical cuts** across 1m/5m/15m, and checked book identifiers, units and **450 independent values** over **50 durable book snapshots**. It observed **50 initial filings** and **50 valuation subjects**, linked three live candle successors, repaired a previously missing bar, applied a filing restatement and read an authenticated explanation.

The packaged hard-stop test from the closure implementation preserved a committed unwitnessed calculation and resumed the exact work, leaving one witnessed result. The large repair population used actual PostgreSQL ledger and worker checkpoints with independently seeded calculation identities. It was not a full market or accounting package replay of thousands of filings. A smaller PostgreSQL fixture admitted and recovered 51 filing obligations before worker activation, confirmed the exact source ID set and exercised two bounded pages. A separate historical test suspended the grant, witnessed a result with no work row, restored the fixture grant and observed the automatic calculation and linked later correction. An actual calculation-transaction deadlock and an administrator-terminated fixture connection each recovered to one durable result. During a compound PostgreSQL and Kafka pause fixture, 10 accepted identities reconciled and 30 technical results drained with zero work pending.

One final-seal retry timed out on the second batch with only the first 50 observations submitted to intake. PostgreSQL retained 150 technical cuts and no rejection receipts for the missing batch. The fixture could sit idle more than the configured ten-second transport timeout while awaiting calculations. The fixed test supplies the synthetic single-byte transport heartbeat from a scheduler independent of its assertions. It preserves production liveness limits and still expects the exact same 102 observation identities. The retry passed.

The sealed build passed 115 default tests. The final source regression passed 119 default tests after four additional test-only accounting and sector cases. The final database and sealed integration run passed 11 tests. Full-session ratios at all 50 package bindings, proactive invalidation for every reference/calendar change and pre-dispatch market catch-up remain open. The targeted deadline, interruption and recovery drills do not establish full-market-day or distributed production equivalence. [Test evidence](evidence/closure-regression.json) · [Source and disposition boundaries](CONSOLIDATED_ACCEPTANCE_MATRIX.md)

## Sealed fixture regression command

The broker and TimescaleDB boundaries were bound to loopback, and the test controls received only the disposable fixture container identifiers. The unit regression and package tests used the same production classes. The four additional accounting tests only changed the test source.

```powershell
mvn -B -ntp -o "-Dmaven.repo.local=$env:USERPROFILE/.m2/repository" -Ppostgres-it `
  "-Dsentinel.fixture.verify-history-calculations=true" "-Dsentinel.fixture.dependency-pause=true" `
  "-Dsentinel.fixture.calculation-outage=true" "-Dsentinel.fixture.closure-calculation-outage=true" `
  "-Dtest=CalculationClosureIT,FinancialPostgresIT,TechnicalLedgerIT,PackagedAcquisitionITCase,HistoryPostgresIT#versionedHttpWorkerFencesClaimsAndReadsCorrectionsAtStrictCut+actualPostgresDeadlockAndConnectionTerminationPreserveExactCheckpoint,MarketDependencyIT" test
```
