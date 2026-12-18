[CmdletBinding()]
param([switch]$Timescale,[switch]$Capacity,[switch]$Faults,[switch]$Online)

$ErrorActionPreference='Stop'
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$databaseImage = if ($Timescale) {
    'timescale/timescaledb-ha:pg16@sha256:98f88217cb7be56655f842d9920f90d0b4893b67b3463f93084548b433ed5c93'
} else {
    'postgres:16@sha256:dd2bf3ce2dc83a81674cf7f217fcfd8a5009a4b325dda5b843bfee82a06cff6f'
}
$environmentNames = @('POSTGRES_PASSWORD','SENTINEL_IT_DB_URL','SENTINEL_IT_DB_USER','SENTINEL_IT_DB_PASSWORD',
    'SENTINEL_SNT02_KAFKA','SENTINEL_SNT02_DOCKER_RUN','SENTINEL_SNT02_DB_CONTAINER','SENTINEL_SNT02_KAFKA_CONTAINER')
$original = @{}
foreach ($name in $environmentNames) { $original[$name] = [Environment]::GetEnvironmentVariable($name,'Process') }
Push-Location -LiteralPath $repo
$run = [Guid]::NewGuid().ToString('N').Substring(0,12)
$db = "sentinel_it_$run"
$label = "com.zerored.sentinel.snt02=$run"
$env:POSTGRES_PASSWORD = [Guid]::NewGuid().ToString('N') + [Guid]::NewGuid().ToString('N')
$dockerDb = $null
$dockerKafka = $null
$evidence = [IO.Directory]::CreateDirectory((Join-Path (Get-Location).Path '../snt02-evidence')).FullName
try {
  $dockerDb = docker run -d --pull=never --name $db --label $label -p 127.0.0.1::5432 -e POSTGRES_PASSWORD -e "POSTGRES_DB=$db" $databaseImage
  if ($LASTEXITCODE -ne 0 -or !$dockerDb) { throw 'Disposable PostgreSQL creation failed' }
  $dbReady = $false
  for($i=0;$i -lt 26;$i++){
    docker exec $dockerDb pg_isready -h 127.0.0.1 -U postgres -d $db | Out-Null
    if ($LASTEXITCODE -eq 0) { $dbReady = $true; break }
    Start-Sleep -Seconds 1
  }
  if (!$dbReady) { throw 'Disposable PostgreSQL did not become ready' }
  docker exec $dockerDb psql -At -X -U postgres -d $db -c 'SHOW server_version'
  if ($Timescale) {
    docker exec $dockerDb psql -X -v ON_ERROR_STOP=1 -U postgres -d $db -c 'CREATE EXTENSION IF NOT EXISTS timescaledb'
    if ($LASTEXITCODE -ne 0) { throw 'TimescaleDB extension setup failed' }
    docker exec $dockerDb psql -At -X -U postgres -d $db -c "SELECT 'TimescaleDB ' || extversion FROM pg_extension WHERE extname='timescaledb'"
  }
  $binding = docker port $dockerDb 5432/tcp
  if ($binding -notmatch '^127[.]0[.]0[.]1:([0-9]{2,5})$') { throw 'Unexpected PostgreSQL binding' }
  $env:SENTINEL_IT_DB_URL = "jdbc:postgresql://127.0.0.1:$($Matches[1])/$db"
  $env:SENTINEL_IT_DB_USER = 'postgres'
  $env:SENTINEL_IT_DB_PASSWORD = $env:POSTGRES_PASSWORD

  $temporaryListener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
  $temporaryListener.Start()
  $brokerPort = $temporaryListener.LocalEndpoint.Port
  $temporaryListener.Stop()
  $env:SENTINEL_SNT02_KAFKA = "127.0.0.1:$brokerPort"
  $vars = @('KAFKA_NODE_ID=1','KAFKA_PROCESS_ROLES=broker,controller',
     "KAFKA_LISTENERS=PLAINTEXT://:${brokerPort},CONTROLLER://:19093", "KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:${brokerPort}",
     'KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER','KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT',
     'KAFKA_CONTROLLER_QUORUM_VOTERS=1@127.0.0.1:19093','KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1',
     'KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1','KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1',
     'KAFKA_AUTO_CREATE_TOPICS_ENABLE=false','KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0','KAFKA_HEAP_OPTS=-Xms256m -Xmx768m')
  $launch = @('run','-d','--pull=never','--name',"sentinel_kafka_$run",'--label',$label,
     '-p',"127.0.0.1:${brokerPort}:${brokerPort}")
  foreach ($v in $vars) { $launch += @('-e',$v) }
  $launch += 'apache/kafka@sha256:fbc7d7c428e3755cf36518d4976596002477e4c052d1f80b5b9eafd06d0fff2f'
  $dockerKafka = docker @launch
  if ($LASTEXITCODE -ne 0 -or !$dockerKafka) { throw 'Disposable Kafka creation failed' }
  $ready = $false
  for($i=0;$i -lt 24;$i++){
    $probe = [Net.Sockets.TcpClient]::new()
    try { $probe.Connect('127.0.0.1',$brokerPort); $ready=$true; break } catch { } finally { $probe.Dispose() }
    Start-Sleep -Seconds 1
  }
  if (!$ready) { docker logs --tail 12 $dockerKafka; throw 'Disposable Kafka endpoint did not become ready' }
  $env:SENTINEL_SNT02_DB_CONTAINER = $dockerDb
  $env:SENTINEL_SNT02_KAFKA_CONTAINER = $dockerKafka
  $env:SENTINEL_SNT02_DOCKER_RUN = $run
  $log = Join-Path $evidence "qualification-$run.log"
  $ErrorActionPreference='Continue'
  $classes = @('MarketActivationTest','MarketWireTest','MarketGatewayTest','HttpBrokerSessionsTest','MarketPostgresIT')
  if ($Capacity) { $classes += 'MarketCapacityIT' }
  if ($Faults) { $classes += 'MarketDependencyIT' }
  $mavenArguments = @('-B','-ntp','-Ppostgres-it',('-Dtest=' + ($classes -join ',')))
  if (!$Online) { $mavenArguments += '-o' }
  if ($Faults) { $mavenArguments += '-Dsentinel.fixture.dependency-pause=true' }
  & mvn @mavenArguments verify *> $log
  $mavenExit = $LASTEXITCODE
  $ErrorActionPreference='Stop'
  Select-String -LiteralPath $log -Pattern '^\[.*(Tests run:|BUILD|COMPILATION ERROR|Failures:|Errors:)|^\[ERROR\] .*\.java|^\[ERROR\] com\.zerored|^Caused by:|^SNT02 ' | Select-Object -First 65 | ForEach-Object { $_.Line }
  Write-Host "Evidence $log"
} finally {
  if ($dockerKafka) { docker rm -f -v $dockerKafka | Out-Null }
  if ($dockerDb) { docker rm -f -v $dockerDb | Out-Null }
  foreach ($name in $environmentNames) { [Environment]::SetEnvironmentVariable($name,$original[$name],'Process') }
  Pop-Location
}
if ($mavenExit -ne 0) { throw "SNT-02 qualification failed ($mavenExit)" }
