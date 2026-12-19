# Reproduce from the Sentinel root

Use Java 21, Maven 3.9.12 with populated local cache and CPython 3.12.10 with sqlite3. [Dependencies](../../research/requirements.txt) are standard-library only. No broker, credentials or external dataset is needed.

~~~powershell
mvn -B -o -ntp clean verify '-Dsentinel.research.series=true'
python scripts/snt07_oracle.py
python scripts/snt05_oracle.py
python -m unittest -v research.test_research
python -m research.verify
python -m research.build --profile MARKET_ONLY
python -m research.build --profile FINANCIAL
python -m research.build --profile GMIE_SYNTHETIC
~~~

Use [RUN_PACKAGED.ps1](RUN_PACKAGED.ps1) from an authorized PowerShell environment with existing Docker and pinned images for the integration check. Run after packaging. It reuses the C.3 isolated fixture preamble and SNT-07 test selection, assigns a distinct prefix and stops only its own resources. The optional pipe consumes the entitled synthetic revision before revocation. Package IDs and real wall clocks vary.

The Java series creates 14 target/snt08a-date.json files. Preserve the input edition during a build. The Python verifier writes ignored var/snt08a.sqlite and var/08-population.json. Rerunning validates sealed artifacts or completes an interrupted transaction. Compare logical IDs against [retained results](evidence/populations.json). Do not publish SQLite files, source packets or generated input panels. The [checksum index](evidence/SHA256SUMS) covers sanitized evidence. Verify with the commands below.

~~~powershell
Get-Content docs/snt-08a/evidence/SHA256SUMS | ForEach-Object {
    $hash,$name = $_ -split '  ',2
    if ((Get-FileHash -Algorithm SHA256 -LiteralPath (Join-Path 'docs/snt-08a/evidence' $name)).Hash -ne $hash) { throw $name }
}
~~~
