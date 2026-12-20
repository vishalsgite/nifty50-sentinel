# Reproduce from the Sentinel root

Use the existing private var stores for historical replay. The tested interpreter was CPython 3.12.10 with the original NumPy 2.2.6 pin. Maven used cached Java 21 dependencies. Keep var, target, generated Java classes, snapshots, receipts and model stores outside Git. A fresh review installation needs the protected historical stores and parent pins to repeat the historical checks. No new external services are required.

~~~powershell
$py='var/08b-env/Scripts/python.exe'
$env:OPENBLAS_NUM_THREADS='1'
$env:OMP_NUM_THREADS='1'
& $py -m indexrepair.historical
& $py -m indexrepair.reproduce
mvn -B -ntp -o clean verify '-Dsentinel.research.series=true' '-Dsentinel.research.statistical=true'
& $py -m indexrepair.generate
& $py -m indexrepair.data
& $py -m unittest research.test_research research.test_boundary research.baseline.test_corpus research.baseline.test_metrics research.baseline.test_models constituent.test_law constituent.test_panel indexlab.test_index indexrepair.test_repair
& $py -m indexrepair.pipeline train c6d36736f018c457fe577642a47b4f91680a62b72cba35b4c7e6a754b462a11d
~~~

Confirm the model and input digests independently against the [selection record](evidence/selection.json). Use the new local post-commit witness from each command for independent reproduction. The reference run used these pins.

~~~powershell
& $py -m indexrepair.pipeline blind fe823e54e7f941d773392c121a057a42a3e78c956634c5279ff00eeea1b4b432
& $py -m indexrepair.evaluate cb88bf0fd749c00cd49ae5685292a99a9a55121de31c8a85c0b9913e16f4f089
& $py -m indexrepair.verify cb88bf0fd749c00cd49ae5685292a99a9a55121de31c8a85c0b9913e16f4f089
& $py -m indexrepair.gates
& $py -m indexrepair.compare
~~~

Host timestamps and elapsed seconds make receipt hashes installation-specific. The matched diagnostic consumes no new labels. The qualified run took 8.49 seconds for fitting and validation, 9.57 seconds for blind publication and 19.20 seconds for settlement, replay and evaluation on this host. Offline execution times give no production latency qualification. Only sanitized aggregates under var/09b-r/aggregate and reviewed manifests belong in the evidence directory.
