# Isolated reproduction

Use Java 21.0.9, Maven 3.9 with the existing cached dependencies, Windows x64, Python 3.12.10 and the [NumPy 2.2.6 pin](../../research/baseline/requirements.txt). Three offline workers use one numerical thread each. Keep target disposable and var private, backed by several GB of local disk. No service startup or external connectors. Only test fixtures and offline programs execute. No installation secrets. The [registered settings](../../constituent/protocol.json) and package source are versioned together.

Run from the Sentinel root. Preserve incumbent artifacts and the original authorization boundary. The previous Python regression needs its SNT-08B development corpus. Where absent generate it once with python -m research.baseline.corpus after Maven, using the same environment. No old holdout scoring is necessary.

~~~powershell
python -m venv var/09a-env
$py='var/09a-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
$env:OMP_NUM_THREADS='1'
& $py -m pip install --only-binary=:all: -r research/baseline/requirements.txt
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
& $py -m constituent.generate
& $py -m constituent.panel
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel
& $py -m constituent.run train 452b53aad8e2ba80aa3ff40f6aaf2460e3b1c83e257fbcb5f88e31a8ad57f308
~~~

The qualification used the already provisioned identical var/08b-env. Check the dataset digest before fitting. Confirm the training bundle 5c7c345342312b0501e67f35e821bf90be4998198d46bddb3fe613734bec2ac8 and preserve its trusted post-commit witness outside the model store. Below are the original witness arguments. For an independent replay substitute the new second digest printed at each stage. Wall timestamps make each witness unique. Verify the per-path model and forecast digests against the retained records before scoring. The parent witness affects the next outer bundle identity.

~~~powershell
& $py -m constituent.run blind 9e4ad285227686e9e1b1b155f1dbc088aca6e4ede55d1298d9d4fdaa8d6ff740
& $py -m constituent.run score 0a474a0ff76b87beef86c0bb50dc0c93d2788cfe5ced03d416a08280b3681c04
& $py -m constituent.verify 0a474a0ff76b87beef86c0bb50dc0c93d2788cfe5ced03d416a08280b3681c04
~~~

The source and model stores are SQLite under var/09a. The model envelope covers the protocol, code fingerprints, training partition, calibration atoms, source schema and synthetic grant. Readback checks the current supplied fixture grant, simulated as-of 2027-05-01 and exclusive expiry 2027-06-01. Local scenarios use fixed fixture clocks. Any deployment would require independent live authorization, revocation and purge of datasets, exports, predictions and backups. These scripts do not provision that service. No executable deserialization or external artifact retrieval.

Only sanitized aggregate files under var/09a/aggregate, the dataset inventory and run notes are eligible for review. Keep detailed diagnostic JSON, generated paths, argument files, model stores and input rows local. [Checksums](evidence/SHA256SUMS) cover the published evidence.
