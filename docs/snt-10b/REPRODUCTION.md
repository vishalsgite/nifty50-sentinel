# Reproduce the isolated checks

Use the canonical Sentinel checkout, Java 21, the pinned CPython 3.12 and NumPy 2.2.6 environment, protected historical registrations, and local postgres:16 and apache/kafka:3.9.0 images. Choose fresh ignored output directories for each run. The runners create random loopback ports and named, isolated resources. They stop their own resources and preserve protected test logs locally.

~~~powershell
$py = 'var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS = '1'
& $py -m serving.verify_history
mvn -B -ntp -o '-DskipTests' package
& $py -m serving.fixture var/10b-install-review fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432 981749
& $py -m serving.validation_probe var/10b-install-review var/10b-proof-review.json
mvn -B -ntp -o '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true' '-Dsentinel.forecast.probe=var/10b-proof-review.json' verify
$env:SENTINEL_TEST_FORECAST_INSTALLATION = 'var/10b-install-review'
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair serving.test_worker
& $py -m serving.binding_qualification var/10b-install-review var/10b-binding-review
& $py -m serving.lane_qualification var/10b-install-review var/10b-lane-review
& $py -m serving.lane_expiry_qualification var/10b-install-review var/10b-expiry-review
~~~

Baseline reproduction is pinned at a11c78ecc3fb88410951cd29b6298c52a9a822fb and uses the preceding SNT-10A catalog with the focused Maven test and sentinel.forecast.reproduce=true. The corrected mode requires a separately pinned proof-bearing installation. The historical digests are also checked with the SNT-10A evidence manifest in addition to serving.verify_history.

Retained initial attempts surfaced a missing checkout catalogue in the wrapped-worker copy, a PostgreSQL readiness race during container initialization, the reference JVM's host timezone rejected by PostgreSQL, and reference consumer restart after database loss. The final harness keeps the healthy nine-horizon timing run separate from fault injection and restarts the reference consumer with the same offset group.
