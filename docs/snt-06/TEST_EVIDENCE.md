# SNT-06 test evidence

| Artifact | Pin |
| --- | --- |
| Reviewed Sentinel C.2 | `5e3f46346e4520d2baf61ab6260a41097a408ad0` |
| Final published C.3 | `f0f3a3dd9690c8fe33bd2409aaaa4781f80298df` |
| Isolated SNT-06 implementation and verification harness | `08f8c034429138d12300a7f18cfb2631059e9f37` |
| GMIE actual authorized upstream | `06a498ffc26ff93a6edbe96d84d56aad005d46cc` |
| Tested SNT-06 jar SHA-256 | `de118966a3fc5203be2849f389dee4344688d8119a8de628d0973f3490ed9d6a` |

Maven clean verification passed all 125 default tests. Four cases exercise the isolated consumer, including an HTTPS handler using an ephemeral trust context, exact GET and bearer, 429 not-before, 403 denial, streaming size restriction, v1 withdrawal lineage, v2 metadata and numeric rights, exact nanosecond cutoff, and 50/50 exact company coverage across two plans. The single complete fixture followed a predeclared population of 50 companies and two sectors. The strict decision cut admitted zero late receipts. The missing-page fixture qualified 25 companies. No response conferred cross-plan snapshot coherence.

The HTTPS transport case serves the v1 example. The v2 tests use independently validated metadata bytes and generated variations for numeric disclosure and boundary cases.

A separate Python Draft 2020-12 validator accepted the exact published v1 example and the invented v2 fixture against the pinned GMIE schemas. The earlier clean C.3 timing failures remain in the C.3 evidence. The unchanged history transport test passed in the SNT-06 clean build.

The 29 selected regression tests passed against separately named PostgreSQL and Kafka fixtures. Three child-process cases exercised the sealed Sentinel jar, including the existing hard-stop handoff with one durably witnessed result and one acknowledged work identity. Flyway applied V1?V19 on a fresh schema. The independent regression comparisons checked 18,120 daily technical values, 324 intraday values, three ratios and four ratio withholding cases, plus 5,027 financial numerical, 2,423 financial withholding and 7,450 financial metadata checks. The warmed package and prepared-state counts are in the sanitized evidence.

## Reproduction

```powershell
mvn -B -ntp -o '-Dmaven.repo.local=C:/Users/vshls/.m2/repository' clean verify
python -m pip install --target target/snt06-schema-tools jsonschema==4.26.0
$env:PYTHONPATH = (Resolve-Path 'target/snt06-schema-tools').Path
python scripts/verify-snt06-wire.py '<read-only GMIE checkout>'
Get-FileHash -Algorithm SHA256 docs/snt-06/evidence/results.json
```

The focused package regression uses the owned PostgreSQL/Kafka environment initialization from the [C.3 fixture runner](../snt-04r-05r-c.3/RUN_BOUNDED_CAPACITY.ps1) through the Kafka readiness and container variable assignments. It launches the clean-verify jar as a child process and runs the following cases.

```powershell
mvn -B -ntp -o '-Dmaven.repo.local=C:/Users/vshls/.m2/repository' -Ppostgres-it `
    '-Dtest=CalculationClosureIT,FinancialPostgresIT,TechnicalContractTest,PackagedAcquisitionITCase#measuresACurrentAllFiftyCutWithACompletePriorSyntheticSession+calculatesFromPackagedAcquisitionAndFinancialIntake+packagedWorkerRecoversACommittedResultAfterHardStopBeforeAcknowledgement' test
python scripts/snt05_oracle.py
```

The GMIE HTTP server in these tests is a schema-faithful loopback fixture. The packaged child tests exercise existing Sentinel functionality separately. Cross-service packaged interoperability and production intelligence remain open. [Sanitized machine-readable evidence](evidence/results.json) · [SHA-256 manifest](evidence/SHA256SUMS)
