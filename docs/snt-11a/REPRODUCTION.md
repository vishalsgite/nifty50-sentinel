# Reproduction

Use the canonical Sentinel root with Java 21, Maven, CPython 3.12 and pinned NumPy, protected registrations and the local PostgreSQL 16, TimescaleDB pg16 and Kafka 3.9 Docker images. Use fresh ignored directories for each fixture. Every runner starts its own loopback resources and stops only those resources. Review sanitized aggregates under this documentation tree.

~~~powershell
$py='var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
& $py -m serving.verify_history
mvn -B -ntp -o '-DskipTests' package
& $py -m serving.fixture var/11a-install-review fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432 981749
& $py -m serving.validation_probe var/11a-install-review var/11a-probe-review.json
mvn -B -ntp -o '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true' '-Dsentinel.forecast.probe=var/11a-probe-review.json' test
$env:SENTINEL_TEST_FORECAST_INSTALLATION='var/11a-install-review'
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair serving.test_worker
& $py -m serving.operational_qualification var/11a-install-review var/11a-ops-review
& $py -m serving.price_history_qualification var/11a-install-review var/11a-history-review
& $py -m serving.operational_lifecycle var/11a-install-review var/11a-route-review
& $py -m serving.lane_qualification var/11a-install-review var/11a-lane-review
& $py -m serving.operational_qualification var/11a-install-review var/11a-capacity-review --capacity --seconds 8
& $py -m serving.operational_qualification var/11a-install-review var/11a-predecessor-review --checks
~~~

For the baseline reproduction, use the sealed SNT-10B 8319557 jar verified against its historical manifest and add --reproduce to the lifecycle fixture. The operational test compiles a private derivative of the existing packaging test class to add independent assertions for a consecutive earlier cut, original GMIE expiry and retained projection. The old Java fixture and predecessor fingerprint remain intact. The original package attempt failed its restart assertion after the original GMIE evidence aged out. The revised fixture checks the retained authoritative expiry without extending TTL and uses an atomic set-based insert for scheduled dispositions.

The isolated real-source inventory requires explicit SNT-11B authorization before any provider, entitlement or production validation. The above commands use synthetic intake, fixture TLS or the separate loopback Kafka fixture. No live credentials or external feeds are needed.
