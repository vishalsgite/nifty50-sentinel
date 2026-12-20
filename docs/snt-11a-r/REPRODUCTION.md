# Reproduce the isolated package run

Use Java 21, Maven, the pinned CPython 3.12 and NumPy environment, and the protected SNT-09B-R registration stores. The fixture uses existing local TimescaleDB pg16 and Apache Kafka 3.9 images. Use a new ignored output directory for each trial. The runner starts its own loopback containers and consumer database and stops only its own resources.

~~~powershell
$py='var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
& $py -m serving.verify_history
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
& $py -m serving.fixture var/11ar-install-review fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432 981749
& $py -m serving.validation_probe var/11ar-install-review var/11ar-probe-review.json
mvn -B -ntp -o verify '-Dsentinel.forecast.probe=var/11ar-probe-review.json'
$env:SENTINEL_TEST_FORECAST_INSTALLATION='var/11ar-install-review'
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair serving.test_worker
& $py -m serving.operational_qualification var/11ar-install-review var/11ar-postgres-review --checks
& $py -m serving.prospective_qualification var/11ar-install-review var/11ar-packaged-review
~~~

The package driver imports the compatible synthetic reference and calendar in private storage, submits cash observations through the existing fixture broker socket and benchmark observations through the independent benchmark admission boundary, and waits on the actual wall clock for the three candidate decisions. Recipient custody uses a separate read-committed Kafka consumer and its own durable database. The independent scalar oracle uses the retained input revisions, SQL results and the recipient evidence. Detailed market observations, model artifacts, logs, recipient keys and credentials stay in ignored local storage.

Failed trials are retained locally. The first bootstrap needed to scope forecast activation to the fixture servlet application. The original general-purpose reference failed the model's divisor check. A later package reached its first nine automatic jobs before the test reader rejected the large exported evidence string. The test reader then used a separate aggregate mapper, keeping the production source and result limits.

A subsequent unpaced tape intake retired before the decision quotes. That run preserved the resulting cash withholdings. The corrected driver waits for durable acknowledgements between warm-up frames so the existing acquisition pending limit remains intact.
