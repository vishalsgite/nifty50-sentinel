# Reproduction and local ownership

Verified on Windows, Java 21.0.9, cached Maven dependencies and CPython 3.12.10 with SQLite and [NumPy 2.2.6](../../research/baseline/requirements.txt). Use the canonical repository root and an isolated working copy for independent replay. The reference run used the preprovisioned var/08b-env. No live configuration, identity, external endpoint or Docker activation is needed. The launcher reads Maven's verified class path and compiles only the offline Java fixture. Keep var and target private. Use three worker processes and one numerical thread each.

~~~powershell
python -m venv var/09b-env
$py='var/09b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
$env:OMP_NUM_THREADS='1'
& $py -m pip install --only-binary=:all: -r research/baseline/requirements.txt
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
& $py -m indexlab.generate
& $py -m indexlab.data
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index
& $py -m indexlab.pipeline train 765135ea526133a637d05aff199e276bf6673703b8c866bb37bdf4758ff8a772
~~~

The historical tests use the retained SNT-08B and SNT-09A development stores. The historical verifier needs the protected SNT-09A blind bundle. Preserve them in place. [Prior reproduction](../snt-09a/INSTALLER_CONFIGURATION_INVENTORY.md) explains rebuilding on another host. A different wall-clock witness on another host requires an independently verified local parent. Supply its SNT-09A blind witness as the optional second argument to indexlab.verify. The registration and every forecast digest must still match the published SNT-09A records. Exact reference commands below use the original pins. For an independent run compare stable bundle contents first and supply the fresh witness printed by each stage.

~~~powershell
& $py -m indexlab.pipeline blind 1ceb15f6a20ee2ffc7f538cf08668ba6f12c15b5df226801f8fb81f5d204686c
& $py -m indexlab.evaluate 908321098c393ef234e81472abbd024705ebc6cc7a7199b5edd4f77e360e9eab
& $py -m indexlab.verify 908321098c393ef234e81472abbd024705ebc6cc7a7199b5edd4f77e360e9eab
& $py -m indexlab.gates
~~~

[Settings](../../indexlab/protocol.json) bind the reference, seeds, windows, authority basis, regularization and candidate menu. Training includes validation. The witnessed run took 4.59 seconds to fit and select, 9.55 seconds to restore and seal blind predictions, and 16.62 seconds for settlement, replay and evaluation. These are single-host wall times across three paths. They do not measure online latency.

Local SQLite stores are content-addressed, checksum validated and tied to the synthetic as-of 2028-05-01 with exclusive expiry 2028-07-01. Preserve trusted pins independently. Store generated paths, class paths, detailed forecasts, labels and all model artifacts only under ignored var/09b. Timing receipts are intentionally nondeterministic. This offline fixed grant has no production authority. Live rights revalidation, expiry enforcement beyond these fixture calls, deletion of exported copies, backups, audit retention and serving security require installation-specific qualification.
