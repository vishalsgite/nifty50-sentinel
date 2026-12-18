[CmdletBinding()]
param(
    [switch]$Offline,
    [switch]$Container,
    [switch]$Timescale
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$run = [Guid]::NewGuid().ToString('N').Substring(0, 12)
$database = "sentinel_it_$run"
$dbImage = if ($Timescale) {
    'timescale/timescaledb-ha:pg16@sha256:98f88217cb7be56655f842d9920f90d0b4893b67b3463f93084548b433ed5c93'
} else {
    'postgres:16@sha256:dd2bf3ce2dc83a81674cf7f217fcfd8a5009a4b325dda5b843bfee82a06cff6f'
}
$tag = "sentinel-snt01-qa:$run"
$label = "com.zerored.sentinel.snt01=$run"
$names = @('POSTGRES_PASSWORD', 'SENTINEL_IT_DB_URL', 'SENTINEL_IT_DB_USER', 'SENTINEL_IT_DB_PASSWORD',
    'SENTINEL_DB_NAME', 'SENTINEL_DB_URL', 'SENTINEL_DB_USER', 'SENTINEL_DB_PASSWORD', 'SENTINEL_DB_SCHEMA',
    'SENTINEL_INSTALLATION_ID', 'SENTINEL_REFERENCE_READ_BEARER')
$original = @{}
foreach ($name in $names) { $original[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }

function Invoke-Docker([string[]]$Arguments) {
    & docker @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Docker $($Arguments[0]) failed ($LASTEXITCODE)" }
}

function Wait-ForHttp([string]$Path, [string]$Expected, [string]$ContainerId) {
    $deadline = (Get-Date).AddSeconds(75)
    do {
        $code = & docker exec $ContainerId curl --silent --max-time 8 -o /dev/null -w '%{http_code}' "http://127.0.0.1:8080$Path"
        if ($LASTEXITCODE -eq 0 -and "$code" -eq $Expected) { return }
        Start-Sleep -Seconds 1
    } while ((Get-Date) -lt $deadline)
    throw "Expected HTTP $Expected at $Path"
}

$dbId = $null
$appId = $null
$networkId = $null
$imageBuilt = $false
Push-Location -LiteralPath $repo
try {
    $env:POSTGRES_PASSWORD = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
    $dbId = Invoke-Docker -Arguments @('run', '-d', '--pull=never', '--label', $label, '--name', $database,
        '-p', '127.0.0.1::5432', '-e', 'POSTGRES_PASSWORD', '-e', "POSTGRES_DB=$database", $dbImage)
    $ready = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        & docker exec $dbId pg_isready -h 127.0.0.1 -U postgres -d $database | Out-Null
        if ($LASTEXITCODE -eq 0) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (!$ready) { throw 'Disposable PostgreSQL did not become ready' }
    $hostPort = Invoke-Docker -Arguments @('port', $dbId, '5432/tcp')
    if ($hostPort -notmatch '^127[.]0[.]0[.]1:([0-9]{2,5})$') { throw 'Unexpected database port binding' }
    $env:SENTINEL_IT_DB_URL = "jdbc:postgresql://127.0.0.1:$($Matches[1])/$database"
    $env:SENTINEL_IT_DB_USER = 'postgres'
    $env:SENTINEL_IT_DB_PASSWORD = $env:POSTGRES_PASSWORD
    $dbVersion = Invoke-Docker -Arguments @('exec', $dbId, 'psql', '-At', '-X', '-U', 'postgres', '-d', $database,
        '-c', 'SHOW server_version')
    Write-Host "Isolated PostgreSQL version $dbVersion"
    if ($Timescale) {
        Invoke-Docker -Arguments @('exec', $dbId, 'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres', '-d',
            $database, '-c', 'CREATE EXTENSION IF NOT EXISTS timescaledb')
        $version = Invoke-Docker -Arguments @('exec', $dbId, 'psql', '-At', '-X', '-U', 'postgres', '-d', $database,
            '-c', "SELECT extversion FROM pg_extension WHERE extname='timescaledb'")
        if (!$version) { throw 'TimescaleDB extension version unavailable' }
        Write-Host "TimescaleDB extension version $version"
    }

    $mavenArgs = @('-B', '-ntp')
    if ($Offline) { $mavenArgs += '-o' }
    $mavenArgs += @('-Ppostgres-it', 'clean', 'verify')
    & mvn @mavenArgs
    if ($LASTEXITCODE -ne 0) { throw "Maven verification failed ($LASTEXITCODE)" }

    if ($Container) {
        $networkId = Invoke-Docker -Arguments @('network', 'create', '--internal', '--label', $label, "sentinel_snt01_$run")
        Invoke-Docker -Arguments @('network', 'connect', $networkId, $dbId)
        Invoke-Docker -Arguments @('build', '--network', 'none', '--tag', $tag, '.')
        $imageBuilt = $true
        $env:SENTINEL_DB_URL = "jdbc:postgresql://${database}:5432/$database"
        $env:SENTINEL_DB_NAME = $database
        $env:SENTINEL_DB_USER = 'postgres'
        $env:SENTINEL_DB_PASSWORD = $env:POSTGRES_PASSWORD
        $env:SENTINEL_DB_SCHEMA = 'sentinel_packaged'
        $env:SENTINEL_INSTALLATION_ID = 'sentinel-docker-it'
        $containerArgs = @('--pull=never', '--label', $label, '--network', $networkId, '--read-only',
            '--tmpfs', '/tmp:rw,noexec,nosuid,size=64m', '--cap-drop', 'ALL', '--security-opt', 'no-new-privileges',
            '--memory', '512m', '--cpus', '1.0',
            '-e', 'SENTINEL_DB_NAME', '-e', 'SENTINEL_DB_URL', '-e', 'SENTINEL_DB_USER', '-e', 'SENTINEL_DB_PASSWORD',
            '-e', 'SENTINEL_DB_SCHEMA', '-e', 'SENTINEL_INSTALLATION_ID')
        $appId = Invoke-Docker -Arguments (@('run', '-d') + $containerArgs + @($tag))
        Wait-ForHttp '/actuator/health/liveness' '200' $appId
        Wait-ForHttp '/actuator/health/readiness' '200' $appId
        Wait-ForHttp '/api/v1/reference/universe' '401' $appId

        $uid = Invoke-Docker -Arguments @('exec', $appId, 'id', '-u')
        if ("$uid" -ne '10001') { throw 'Image must run as UID 10001' }
        Invoke-Docker -Arguments @('stats', '--no-stream', '--format', 'Container smoke CPU={{.CPUPerc}} memory={{.MemUsage}}', $appId)
        $fixtureDir = (Resolve-Path -LiteralPath 'fixtures/reference').Path
        $fixtureName = 'synthetic-50-v1.json'
        $checksum = '26f0bd0c9ddd9d6f00ae0f0c0eb9ab24133f51ae2220bb47260138963c8866cf'
        $importArguments = @('run', '--rm') + $containerArgs +
            @('--mount', "type=bind,source=$fixtureDir,target=/fixtures,readonly",
              '-e', 'SPRING_PROFILES_ACTIVE=local,import', '-e', 'SENTINEL_IMPORT_ROOT=/fixtures',
              '-e', "SENTINEL_IMPORT_FILE=$fixtureName", '-e', "SENTINEL_IMPORT_SHA256=$checksum", $tag)
        $output = Invoke-Docker -Arguments $importArguments
        $result = $output | Where-Object { $_ -match '^[{]"attemptId"' } | Select-Object -Last 1 | ConvertFrom-Json
        if ($result.disposition -ne 'ACCEPTED' -or $result.submittedRecords -ne 51 -or $result.rejectedRecords -ne 0) {
            throw 'Packaged synthetic import did not reconcile'
        }
        Write-Host "Packaged CLI disposition=$($result.disposition) submitted=$($result.submittedRecords) rejected=$($result.rejectedRecords)"
        $replayOutput = Invoke-Docker -Arguments $importArguments
        $replayed = $replayOutput | Where-Object { $_ -match '^[{]"attemptId"' } | Select-Object -Last 1 | ConvertFrom-Json
        if ($replayed.disposition -ne 'ALREADY_ACCEPTED' -or $replayed.editionId -ne $result.editionId) {
            throw 'Packaged exact replay did not preserve the edition'
        }
        Write-Host 'Packaged exact replay preserved the edition'
        Invoke-Docker -Arguments @('stop', $dbId) | Out-Null
        Wait-ForHttp '/actuator/health/readiness' '503' $appId
        Wait-ForHttp '/actuator/health/liveness' '200' $appId
        Write-Host 'Packaged HTTP probes passed healthy and with isolated database unavailable. Read API requires a bearer.'
    }
} finally {
    if ($appId) { & docker rm -f -v $appId | Out-Null }
    if ($dbId) { & docker rm -f -v $dbId | Out-Null }
    if ($networkId) { & docker network rm $networkId | Out-Null }
    if ($imageBuilt) { & docker image rm $tag | Out-Null }
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $original[$name], 'Process') }
    Pop-Location
}
