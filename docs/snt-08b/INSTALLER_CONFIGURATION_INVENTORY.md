# Local synthetic qualification

Prerequisites on the qualification host were Windows x64, CPython 3.12.10 with SQLite, Java 21.0.9, Maven 3.9.12 with cached dependencies and Docker 29.9.3 with the existing isolated PostgreSQL and Kafka verification images. Provision only [NumPy 2.2.6](../../research/baseline/requirements.txt) from an authorized package source. No service startup, broker identities, real evidence or new database migrations. Keep target and var private. Reserve several GB for the retained fixture inputs and outputs. Three generator and training workers are used, with one numerical thread each. Keep the default interpreter on PATH for the packaged, standard-library-only bridge.

Run from the pinned Sentinel root. The clean build recreates disposable target fixtures. Use an isolated workspace for independent reproduction, retaining the canonical evidence. Run the package script only with authorized Docker access. Its resource prefix is sentinel-snt08b. It preserves incumbent infrastructure.

~~~powershell
python -m venv var/08b-env
$py='var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
$env:OMP_NUM_THREADS='1'
& $py -m pip install --only-binary=:all: -r research/baseline/requirements.txt
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
./docs/snt-08b/RUN_PACKAGED.ps1
python -m research.verify
& $py -m research.baseline.corpus
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models
& $py -m research.baseline.train
~~~

Confirm the printed registration against the authorized pin before blind materialization. This reference run used the following exact command.

~~~powershell
& $py -m research.baseline.forecast 2776ba4c8965fd853d85aabab2c878c57078f79a587e7913043d4b55e122c37a
~~~

Final scoring is a separate operation. Verify the frozen prediction manifest first. The following commands reproduce an already opened, synthetic holdout. Never treat a rerun as an independent confirmation.

~~~powershell
$blind='b6caa9664f42bc86b8214d7518a239ab2e3c4cc0111d38fa3c9905afa2e5db80'
& $py -m research.baseline.evaluate $blind
& $py scripts/snt08b_summary.py
& $py -m scripts.snt08b_verify $blind
Get-Content docs/snt-08b/evidence/SHA256SUMS | ForEach-Object {
    $hash,$name = $_ -split '  ',2
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path 'docs/snt-08b/evidence' $name)).Hash -ne $hash) { throw $name }
}
~~~

Generator, calendar, target, clipping, loss and split parameters are release-pinned research settings. Editing them creates a new research edition. The installer must provision private disk, runtime and environment versions, trusted release digests, authorized clock and grant management, retention and cleanup ownership and compatible native linear algebra. A new environment requires fresh numerical and reproducibility verification.
