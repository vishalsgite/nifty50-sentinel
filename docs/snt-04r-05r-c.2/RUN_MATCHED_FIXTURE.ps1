param(
    [ValidateSet('matched','full-extended')][string]$Profile='matched',
    [switch]$SkipPackaged
)

$ErrorActionPreference='Stop'
if (!(Test-Path -LiteralPath 'pom.xml') -or !(Test-Path -LiteralPath 'target/nifty50-sentinel-0.1.0-SNAPSHOT.jar')) {
    throw 'Build the sealed Sentinel package from the repository root before running the fixture'
}
$run=[Guid]::NewGuid().ToString('N').Substring(0,12)
$db="sentinel_it_$run"
$pgName="sentinel-closure-$run-pg"
$brokerName="sentinel-closure-$run-kafka"
$label="sentinel.phase=snt0405rc-$run"
$evidence=(New-Item -ItemType Directory -Force -Path 'target/c2-fixture-evidence').FullName
$env:POSTGRES_PASSWORD=[Guid]::NewGuid().ToString('N')+[Guid]::NewGuid().ToString('N')
$pg=$null
$broker=$null
try {
    $pg=docker run -d --pull=never --name $pgName --label $label -p 127.0.0.1::5432 -e POSTGRES_PASSWORD -e "POSTGRES_DB=$db" 'timescale/timescaledb-ha:pg16@sha256:98f88217cb7be56655f842d9920f90d0b4893b67b3463f93084548b433ed5c93' -c 'shared_preload_libraries=timescaledb,pg_stat_statements' -c 'pg_stat_statements.track=all'
    if($LASTEXITCODE -ne 0 -or !$pg){throw 'Could not create fixture PostgreSQL'}
    $ready=$false
    for($i=0;$i -lt 30;$i++) {
        docker exec $pg pg_isready -h 127.0.0.1 -U postgres -d $db | Out-Null
        if($LASTEXITCODE -eq 0){$ready=$true;break}
        Start-Sleep -Seconds 1
    }
    if(!$ready){throw 'PostgreSQL readiness timeout'}
    docker exec $pg psql -AtX -v ON_ERROR_STOP=1 -U postgres -d $db -c 'CREATE DATABASE sentinel_intelligence'
    if($LASTEXITCODE -ne 0){throw 'Could not create fixture intelligence database'}
    $binding=docker port $pg 5432/tcp
    if($binding -notmatch '^127[.]0[.]0[.]1:([0-9]{2,5})$'){throw 'Unexpected fixture network binding'}
    $env:SENTINEL_IT_DB_URL="jdbc:postgresql://127.0.0.1:$($Matches[1])/$db"
    $env:SENTINEL_IT_DB_USER='postgres'
    $env:SENTINEL_IT_DB_PASSWORD=$env:POSTGRES_PASSWORD
    $env:SENTINEL_INTELLIGENCE_IT_URL=$env:SENTINEL_IT_DB_URL.Replace("/$db",'/sentinel_intelligence')
    $env:SENTINEL_INTELLIGENCE_IT_USER='postgres'
    $env:SENTINEL_INTELLIGENCE_IT_PASSWORD=$env:POSTGRES_PASSWORD
    docker exec $pg psql -AtX -v ON_ERROR_STOP=1 -U postgres -d $db -c 'CREATE DATABASE sentinel_snt03'
    if($LASTEXITCODE -ne 0){throw 'Could not create fixture historical database'}
    $env:SENTINEL_HISTORY_IT_DB_URL=$env:SENTINEL_IT_DB_URL.Replace("/$db",'/sentinel_snt03')
    $env:SENTINEL_HISTORY_IT_DB_USER='postgres'
    $env:SENTINEL_HISTORY_IT_DB_PASSWORD=$env:POSTGRES_PASSWORD

$listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
$listener.Start()
$port=$listener.LocalEndpoint.Port
$listener.Stop()
$env:SENTINEL_SNT02_KAFKA="127.0.0.1:$port"
$values=@('KAFKA_NODE_ID=1','KAFKA_PROCESS_ROLES=broker,controller',
    "KAFKA_LISTENERS=PLAINTEXT://:$port,CONTROLLER://:19093","KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://127.0.0.1:$port",
    'KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER','KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT',
    'KAFKA_CONTROLLER_QUORUM_VOTERS=1@127.0.0.1:19093','KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1',
    'KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1','KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1',
    'KAFKA_AUTO_CREATE_TOPICS_ENABLE=false','KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0','KAFKA_HEAP_OPTS=-Xms256m -Xmx768m')
$runArgs=@('run','-d','--pull=never','--name',$brokerName,'--label',$label,'-p',"127.0.0.1:$($port):$port")
foreach($value in $values){$runArgs+=@('-e',$value)}
$runArgs+='apache/kafka@sha256:fbc7d7c428e3755cf36518d4976596002477e4c052d1f80b5b9eafd06d0fff2f'
$broker=docker @runArgs
if($LASTEXITCODE -ne 0 -or !$broker){throw 'Could not create isolated Kafka'}
$kafkaReady=$false
for($i=0;$i -lt 40;$i++) {
    $probe=[Net.Sockets.TcpClient]::new()
    try {$probe.Connect('127.0.0.1',$port);$kafkaReady=$true;break} catch {} finally {$probe.Dispose()}
    Start-Sleep -Seconds 1
}
if(!$kafkaReady){throw 'Kafka readiness timeout'}
$env:SENTINEL_SNT02_DOCKER_RUN=$run
$env:SENTINEL_SNT02_DB_CONTAINER=([string]$pg).Trim()
$env:SENTINEL_SNT02_KAFKA_CONTAINER=([string]$broker).Trim()


$ErrorActionPreference='Continue'
$verified=0
$seal=(Resolve-Path -LiteralPath 'target/nifty50-sentinel-0.1.0-SNAPSHOT.jar').Path
$classes=(Resolve-Path -LiteralPath 'target/test-classes').Path
$assertJ=(Get-ChildItem "$env:USERPROFILE/.m2/repository/org/assertj/assertj-core" -Recurse -Filter 'assertj-core-*.jar' |
    Where-Object {$_.Name -notlike '*sources*' -and $_.Name -notlike '*javadoc*'} | Sort-Object Name -Descending | Select-Object -First 1).FullName
if(!$assertJ){throw 'Fixture assertion dependency unavailable'}
$java=Join-Path $env:JAVA_HOME 'bin/java.exe'
$cpu=docker info --format '{{.NCPU}} {{.MemTotal}}'
Write-Output "C2 final run $run Docker CPU/memory $cpu"
Get-FileHash -Algorithm SHA256 -LiteralPath $seal | Select-Object Hash
docker exec $pg psql -AtX -v ON_ERROR_STOP=1 -U postgres -d $db -c 'CREATE EXTENSION IF NOT EXISTS pg_stat_statements'
if($LASTEXITCODE -ne 0){throw 'Fixture profiling could not start'}
$trialModes=@('technical-financial-history','acquisition','technical','technical-financial','full-extended')
if($Profile -eq 'full-extended'){$trialModes=@('full-extended')}
foreach($trialMode in $trialModes) {
    $mode=$trialMode
    $sustain=95
    $rateList='250,500'
    if($trialMode -eq 'full-extended'){$mode='technical-financial-history';$sustain=150;$rateList='250'}
    $artifactMode=$trialMode
    $artifacts=(New-Item -ItemType Directory -Path (Join-Path $evidence "capacity-$run-$artifactMode")).FullName
    $trial=Join-Path $evidence "c2-final-capacity-$run-$artifactMode.log"
    docker exec $pg psql -AtX -v ON_ERROR_STOP=1 -U postgres -d $db -c 'SELECT pg_stat_statements_reset()' | Out-Null
    $perf=Join-Path $evidence "c2-final-resource-$run-$artifactMode.txt"
    docker inspect --format '{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}} {{range .Mounts}}{{.Type}} {{end}}' $pgName $brokerName *> $perf
    docker exec $pg psql -AtX -U postgres -d $db -c 'SELECT wal_records,wal_fpi,wal_bytes,wal_write,wal_sync FROM pg_stat_wal' -c 'SELECT checkpoints_timed,checkpoints_req,checkpoint_write_time,checkpoint_sync_time,buffers_checkpoint FROM pg_stat_bgwriter' *>> $perf
    $benchArgs=@('-Duser.timezone=UTC',"-Dloader.path=$classes,$assertJ",
        '-Dloader.main=com.zerored.sentinel.market.store.MarketCapacityIT',
        "-Dsentinel.fixture.analytics=$mode","-Dsentinel.fixture.rates=$rateList",
        '-Dsentinel.fixture.maximum-seconds=8','-Dsentinel.fixture.sustain-250=true',"-Dsentinel.fixture.sustained-seconds=$sustain",
        '-Dsentinel.fixture.continue-rates=true','-Dsentinel.fixture.market-lag-seconds=920',
        '-cp',$seal,'org.springframework.boot.loader.launch.PropertiesLauncher',$artifacts)
    & $java @benchArgs *> $trial
    $code=$LASTEXITCODE
    Write-Output "Mode $artifactMode exit $code, log $trial"
    if($code -ne 0){$verified=$code}
    Select-String -LiteralPath $trial -SimpleMatch 'SNT02 CAPACITY ' | ForEach-Object {
        $body=$_.Line.Substring($_.Line.IndexOf('{')) | ConvertFrom-Json
        [pscustomobject]@{mode=$body.mode; rate=$body.rate; seconds=$body.seconds; actualRate=$body.actualOfferedPerSec; offered=$body.offered; accepted=$body.accepted; duplicates=$body.duplicates; rejected=$body.rejected; missing=$body.missing; p99=$body.milliseconds.receiveToIndependentBoth.p99; unseenKafka=$body.unseenKafkaIds} | ConvertTo-Json -Compress
    }
    docker exec $pg psql -AtX -U postgres -d $db -c 'SELECT wal_records,wal_fpi,wal_bytes,wal_write,wal_sync FROM pg_stat_wal' -c 'SELECT checkpoints_timed,checkpoints_req,checkpoint_write_time,checkpoint_sync_time,buffers_checkpoint FROM pg_stat_bgwriter' -c "SELECT backend_type,object,context,reads,writes,fsyncs FROM pg_stat_io WHERE backend_type IN ('client backend','checkpointer','walwriter') ORDER BY 1,2,3" *>> $perf
    $sql=@'
SELECT calls,round(total_exec_time::numeric,2),round(mean_exec_time::numeric,3),rows,
 CASE WHEN query ILIKE '%calculation_work%' THEN 'work'
      WHEN query ILIKE '%calculation_revision%' THEN 'calculation result'
      WHEN query ILIKE '%financial_filing%' THEN 'filing'
      WHEN query ILIKE '%market_candle_revision%' THEN 'candle'
      WHEN query ILIKE '%market_outbox%' THEN 'outbox'
      WHEN query ILIKE '%market_receipt%' THEN 'receipt'
      WHEN query ~* '^(COMMIT|BEGIN|ROLLBACK)' THEN 'transaction boundary'
      WHEN query ILIKE '%market_observation%' THEN 'observation'
      WHEN query ILIKE '%reference_%' THEN 'reference'
      ELSE 'other' END
FROM pg_stat_statements WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database())
ORDER BY total_exec_time DESC LIMIT 35
'@
    docker exec $pg psql -AtX -U postgres -d $db -c $sql *> (Join-Path $evidence "c2-final-sql-profile-$run-$artifactMode.txt")

    $audit=@'
SELECT schema_name FROM information_schema.schemata
WHERE schema_name LIKE 'sentinel_snt02_%'
ORDER BY schema_name
'@
    $schemas=docker exec $pg psql -AtX -U postgres -d $db -c $audit
    $query=@'
SELECT 'market',count(*),count(*) FILTER (WHERE live_calculation_checked),
       count(*) FILTER (WHERE price_calculation_checked)
FROM market_outbox WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL;
SELECT 'live-source',live_calculation_disposition,count(*) FROM market_outbox
WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL GROUP BY 2 ORDER BY 2;
SELECT 'price-source',price_calculation_disposition,count(*) FROM market_outbox
WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL GROUP BY 2 ORDER BY 2;
SELECT 'work-completed-or-archived',kind,disposition,count(*) FROM calculation_work_outcome GROUP BY 2,3 ORDER BY 2,3;
SELECT 'work',kind,CASE WHEN terminal IS NOT NULL THEN terminal WHEN lease_until>clock_timestamp() THEN 'LEASED'
       WHEN available_at<=clock_timestamp() THEN 'READY' ELSE 'FUTURE' END,count(*) FROM calculation_work GROUP BY 2,3 ORDER BY 2,3;
SELECT 'revisions',family,count(*),count(known_at),count(publication_abandoned_at) FROM calculation_revision GROUP BY 2 ORDER BY 2;
SELECT 'persist-to-witness-ms',family,count(*),percentile_cont(0.99) WITHIN GROUP
 (ORDER BY extract(epoch FROM known_at-persisted_at)*1000)
 FROM calculation_revision WHERE known_at IS NOT NULL AND persisted_at IS NOT NULL GROUP BY 2 ORDER BY 2;
SELECT 'history',count(*),count(calculation_enqueued_at) FROM history_result WHERE disposition='COMPLETE' AND witnessed_at IS NOT NULL;
SELECT 'financial',count(*),count(calculation_enqueued_at) FROM financial_filing WHERE known_at IS NOT NULL;
'@
    foreach($schema in $schemas) {
        if($schema -notmatch '^sentinel_snt02_[a-f0-9]{32}$'){throw 'Unexpected fixture schema name'}
        $audited=Join-Path $evidence "c2-final-obligations-$run-$schema.txt"
        if(!(Test-Path -LiteralPath $audited)) {
            Write-Output "Audited $artifactMode schema $schema"
            docker exec $pg psql -AtX -v ON_ERROR_STOP=1 -U postgres -d $db -c "SET search_path TO $schema,public;$query" *> $audited
            if($LASTEXITCODE -ne 0){$verified=$LASTEXITCODE}
        }
    }
}

if(!$SkipPackaged) {
    $packagedLog=Join-Path $evidence "c2-final-packaged-$run.log"
    mvn -B -ntp -o "-Dmaven.repo.local=$env:USERPROFILE/.m2/repository" -Ppostgres-it '-Dtest=CalculationClosureIT,PackagedAcquisitionITCase' test *> $packagedLog
    if($LASTEXITCODE -ne 0){$verified=$LASTEXITCODE}
    rg 'Tests run:|BUILD|SNT04RC1 DECISION' $packagedLog | Select-Object -Last 7
}
} finally {
    if($broker){docker stop $brokerName | Out-Null}
    if($pg){docker stop $pgName | Out-Null}
}
exit $verified
