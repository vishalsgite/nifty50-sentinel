# Synthetic verification only. Run after the default package build.
$repo=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$prior=$env:SENTINEL_RESEARCH_FIXTURE
Push-Location $repo
try {
    $env:SENTINEL_RESEARCH_FIXTURE='1'
    $ErrorActionPreference='Stop'
    $mavenSettings=@('-B','-ntp','-o')
    $bootstrap=[System.IO.File]::ReadAllText((Resolve-Path 'docs/snt-04r-05r-c.3/RUN_BOUNDED_CAPACITY.ps1'))
    $boundary=$bootstrap.IndexOf("$"+'ErrorActionPreference=''Continue''')
    $checks=[System.IO.File]::ReadAllText((Resolve-Path 'docs/snt-07/RUN_SYNCHRONIZED.ps1'))
    $checks=$checks.Substring($checks.IndexOf('$mavenCases=')); $checks=$checks.Substring(0,$checks.IndexOf("'@"))
    & ([scriptblock]::Create($bootstrap.Substring(0,$boundary).Replace('sentinel-closure-','sentinel-snt08a-').Replace('snt0405rc-','snt08a-')+$checks))
} finally {
    $env:SENTINEL_RESEARCH_FIXTURE=$prior
    Pop-Location
}
