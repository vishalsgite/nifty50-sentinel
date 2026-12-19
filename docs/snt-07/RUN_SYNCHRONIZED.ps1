param([string]$MavenCache)
$ErrorActionPreference='Stop'
$mavenSettings=@('-B','-ntp','-o')
if($MavenCache){$mavenSettings+=("-Dmaven.repo.local="+$MavenCache)}
$repo=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
Push-Location $repo
try {
    mvn @mavenSettings clean verify
    if($LASTEXITCODE -ne 0){throw 'Default regression failed'}
    python scripts/snt07_oracle.py
    if($LASTEXITCODE -ne 0){throw 'Basket Decimal oracle failed'}
    python scripts/snt05_oracle.py | Out-Null
    if($LASTEXITCODE -ne 0){throw 'Financial Decimal oracle failed'}
    $prior=(Resolve-Path -LiteralPath 'docs/snt-04r-05r-c.3/RUN_BOUNDED_CAPACITY.ps1').Path
    $bootstrap=[System.IO.File]::ReadAllText($prior)
    $boundary=$bootstrap.IndexOf("$"+'ErrorActionPreference=''Continue''')
    if($boundary -lt 0){throw 'Pinned C.3 fixture preamble is unavailable'}
    $checks=@'
$mavenCases='-Dtest=CompanyIntelligencePostgresIT,CalculationClosureIT#completedSourceRequeuedForWithdrawalHasFourNewOutcomes+syntheticWithdrawalKeepsHistoricalViewAndDispatchesEvenAfterGrantAbsence+historicalWindowsRetainTheEarliestDirtyCutWhenTheirEndCoalesces,PackagedAcquisitionITCase#synchronizedCompanyBasket'
mvn @mavenSettings -Ppostgres-it $mavenCases test
if($LASTEXITCODE -ne 0){throw "Isolated SNT-07 suite failed with exit $LASTEXITCODE"}
} finally {
    if($pg){docker stop ([string]$pg).Trim() | Out-Null}
    if($broker){docker stop ([string]$broker).Trim() | Out-Null}
}
'@
    & ([scriptblock]::Create($bootstrap.Substring(0,$boundary).Replace('sentinel-closure-','sentinel-snt07-').Replace('snt0405rc-','snt07-')+$checks))
    Get-FileHash -Algorithm SHA256 -LiteralPath 'target/nifty50-sentinel-0.1.0-SNAPSHOT.jar'
} finally {
    Pop-Location
}
