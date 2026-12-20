# Reproduction

Use the canonical Sentinel checkout, Java 21, Maven, pinned CPython/NumPy, Docker with the existing local TimescaleDB pg16 and Kafka 3.9 images, and the protected registration files. The package runners allocate separate loopback resources and stop their own containers. Use fresh ignored output directories.

~~~powershell
$py = 'var/08b-env/Scripts/python.exe'
$install = 'var/10b-install-a'
$env:OPENBLAS_NUM_THREADS = '1'
$env:SENTINEL_TEST_FORECAST_INSTALLATION = $install
& $py -m serving.verify_history
& $py -m serving.validation_probe $install var/11af-probe-review.json
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true' '-Dsentinel.forecast.probe=var/11af-probe-review.json'
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair serving.test_worker
& $py -m serving.operational_qualification $install var/11af-review-postgres --checks
& $py -m serving.prospective_qualification $install var/11af-review-prospective
& $py -m serving.decision_qualification $install var/11af-review-outage
& $py -m serving.audit_inventory docs/snt-11a-f/evidence/inventory.json --check
~~~

The existing installation can be recreated using the protected artifacts through the [SNT-11A-R fixture instructions](../snt-11a-r/REPRODUCTION.md). Neither package runner trains a model. The successful source-to-recipient run and the outage run used the same sealed executable. Their aggregate records include its SHA-256. Rebuilding the package may alter archive metadata and the archive digest.

For the V28 reproduction, use an isolated retained fixture configured for elapsed minutes 32, 33 and 34. Generate expected clocks from its approved session opening. After the final decision?s freeze deadline, count inputs in prospective_forecast_input and join each input to forecast_authority and forecast_job. Reconcile against the three explicit configured slots, including unmatched slots. In the retained inspection the expected cut decisions were 2026-12-20 05:11, 05:12 and 05:13 UTC. The last slot was absent. Preserve the original clocks and inspect the database read-only.

Verify the new and prior evidence manifests from the repository root:

~~~powershell
foreach ($phase in 'snt-10a','snt-10b','snt-11a','snt-11a-r','snt-11a-f') {
    $directory = "docs/$phase/evidence"
    foreach ($line in Get-Content "$directory/SHA256SUMS") {
        if ($line -match '^([a-f0-9]{64})\s+(.+)$') {
            if ((Get-FileHash -LiteralPath "$directory/$($Matches[2])" -Algorithm SHA256).Hash -ne $Matches[1]) {
                throw "Evidence checksum failed for $directory/$($Matches[2])"
            }
        }
    }
}
~~~
