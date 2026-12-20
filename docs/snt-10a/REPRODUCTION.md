# Reproduce the private qualification

Run from the canonical Sentinel root with Java 21, Maven, CPython 3.12, NumPy 2.2.6, the protected historical registration stores and Docker with the local PostgreSQL 16 image. Use new names under the ignored var directory for each run. The runner starts an isolated database on a random loopback port and stops it after the run. It leaves the stopped test container and private logs for diagnosis.

~~~powershell
$py = 'var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS = '1'
& $py -m serving.verify_history
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
& $py -m serving.fixture var/10a-install-review fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432 104729
$env:SENTINEL_TEST_FORECAST_INSTALLATION = 'var/10a-install-review'
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair serving.test_worker
& $py -m serving.qualification var/10a-install-review var/10a-review
~~~

The qualification interrupts only child processes and the PostgreSQL container created by that invocation. Grant and lease fault injections apply only to its private synthetic rows. Original fixture populations remain sealed. The new fixture never emits settled price labels. The replay reads a single pre-existing label-free feature cut. Review only sanitized aggregate JSON and the manifest under evidence.
