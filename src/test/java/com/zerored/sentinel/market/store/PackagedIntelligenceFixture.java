package com.zerored.sentinel.market.store;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.financial.FinancialFacts;
import com.zerored.sentinel.history.History;
import com.zerored.sentinel.market.FixtureBroker;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData;
import com.zerored.sentinel.market.MarketGateway;
import com.zerored.sentinel.market.MarketMeters;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.market.MarketRuntime;
import com.zerored.sentinel.market.MarketSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.support.GenericApplicationContext;

import static com.zerored.sentinel.market.WireFixture.frame;
import static com.zerored.sentinel.market.WireFixture.packet;
import static com.zerored.sentinel.market.WireFixture.token;
import static com.zerored.sentinel.market.store.MarketQaSupport.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Launches the sealed artifact with the existing fixture transport and real HTTP, TimescaleDB and Kafka. */
public final class PackagedIntelligenceFixture {
    private static final tools.jackson.databind.json.JsonMapper JSON = ReferenceFormat.mapper();

    private PackagedIntelligenceFixture() {}

    public static void main(String[] args) throws Exception {
        assertThat(MarketRuntime.class.getResource("MarketRuntime.class").toString()).contains("BOOT-INF/classes");
        var files=Path.of(args[0]);
        boolean synchronizedCut=args.length==2&&"basket".equals(args[1]);
        boolean withGmie=synchronizedCut||args.length==2&&"gmie".equals(args[1]);
        boolean warmed=args.length==2&&"warmed".equals(args[1]);
        boolean coherent=warmed||args.length==2&&"coherent".equals(args[1]);
        var meters=new SimpleMeterRegistry();
        try (var seed=new MarketQaSupport(files); var http=HttpClient.newHttpClient()) {
            seed.journal.disarm(seed.stream);
            assertThat(seed.journal.release(seed.lease)).isTrue();
            Instant now=now();
            Instant cut=synchronizedCut?Instant.ofEpochSecond((now.getEpochSecond()/60+4)*60):coherent?Instant.ofEpochSecond(now.getEpochSecond()+(warmed?110:45))
                    :Instant.ofEpochSecond(now.getEpochSecond()/900*900);
            Instant sessionFrom=cut.minusSeconds(warmed?180:900);
            var sessionWindows=new ArrayList<MarketCalendar.Window>();
            if (warmed) {
                sessionWindows.add(new MarketCalendar.Window(MarketData.Phase.CONTINUOUS,
                        sessionFrom.minusSeconds(86400),cut.minusSeconds(86400)));
            }
            sessionWindows.add(new MarketCalendar.Window(MarketData.Phase.SPECIAL_CONTINUOUS,sessionFrom,cut.plusSeconds(5400)));
            var day=LocalDate.ofInstant(cut,History.EXCHANGE_ZONE);
            var proof=seed.roster.calendar();
            var edition=new MarketCalendar.Edition(1,Scope.SYNTHETIC,proof.id(),proof.version(),proof.zone(),proof.evidence(),
                    day.minusDays(1).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),
                    day.plusDays(2).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),sessionFrom.minusSeconds(warmed?86410:10),now.plusSeconds(3600),sessionWindows);
            var artifact=files.resolve("intelligence-calendar.json");
            byte[] calendar=JSON.writeValueAsBytes(edition);
            Files.write(artifact,calendar);
            var marketCalendar=new MarketCalendar(edition);
            var operator=UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
            var reader=UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
            var document=JSON.readTree(Files.readAllBytes(files.resolve("snt02-50-cash.json")));
            var taxonomy=document.path("slices").get(0).path("taxonomy");
            var settings=new HashMap<String,Object>(Map.ofEntries(
                    Map.entry("server.port",0),Map.entry("sentinel.technical.enabled",true),
                    Map.entry("sentinel.technical.calendar-file",artifact.toString()),
                    Map.entry("sentinel.technical.calendar-sha256",MarketNormalizer.digest(calendar)),
                    Map.entry("sentinel.technical.read-bearer",reader),Map.entry("sentinel.technical.operator-bearer",operator),
                    Map.entry("sentinel.technical.fixture-expires-at",now.plusSeconds(1800).toString()),
                    Map.entry("sentinel.financial.enabled",true),Map.entry("sentinel.financial.read-bearer",reader),
                    Map.entry("sentinel.financial.operator-bearer",operator),
                    Map.entry("sentinel.financial.fixture-expires-at",now.plusSeconds(1800).toString()),
                    Map.entry("sentinel.financial.fixture-source","synthetic-operational"),
                    Map.entry("sentinel.calculations.technical",true),Map.entry("sentinel.calculations.financial",true),
                    Map.entry("sentinel.calculations.valuation-cadence","2s")));
            if (warmed||synchronizedCut) {
                settings.put("sentinel.technical.benchmark-source","synthetic-independent-index");
                settings.put("sentinel.technical.benchmark-authority",UUID.randomUUID().toString());
            }
            if (synchronizedCut) {
                settings.put("sentinel.basket.enabled",true);
                settings.put("sentinel.basket.window",2);
                settings.put("sentinel.basket.minimum",2);
            }
            taxonomy.path("sectors").forEach(sector ->
                    settings.put("sentinel.financial.sectors."+sector.path("id").asText(),"INDUSTRIAL"));
            var broker=new FixtureBroker.Bss(CLOCK,"sentinel",1,new FixtureBroker.AllocationGroup(1));
            broker.useSession(seed.stream.sessionId());
            var wire=new FixtureBroker.Socket();
            String topic=newTopic("operational-intelligence");
            ApplicationContextInitializer<GenericApplicationContext> adapter=context ->
                    context.registerBean("packagedFixtureRuntime", MarketRuntime.class, () -> new MarketRuntime(
                            context.getBean(MarketSettings.class),
                            new MarketRuntime.Plan(Scope.SYNTHETIC,new MarketGateway.Grant("fixture-intelligence",
                                    "demo-fixture",now().plusSeconds(1800),Duration.ofHours(1),false),200),
                            context.getBean(MarketJournal.class),broker,FixtureBroker.authority("sentinel",1),wire,
                            () -> seed.roster,marketCalendar,sink(topic,topic),new MarketMeters(meters),() -> {},CLOCK));
            try (var gmie=withGmie?new PackagedGmieScenario(seed,settings,files,reader,operator):null;
                 var app=start(seed.schema,files,settings,adapter,WebApplicationType.SERVLET);
                 var heartbeat=java.util.concurrent.Executors.newSingleThreadScheduledExecutor()) {
                String root="http://127.0.0.1:"+app.getEnvironment().getRequiredProperty("local.server.port");
                var runtime=app.getBean(MarketRuntime.class);
                await(() -> runtime.status().gateway().dispatched()==50,Duration.ofSeconds(25),"fixture subscriptions");
                // Model the broker's transport-only heartbeat independently of calculation and assertion latency.
                heartbeat.scheduleAtFixedRate(() -> wire.latest().emit(new byte[]{0}),0,1,java.util.concurrent.TimeUnit.SECONDS);
                var sql=seed.jdbc;
                String ledger=seed.table("calculation_revision");
                String work=seed.table("calculation_work");
                int fiscalYear=day.getMonthValue()<4?day.getYear()-1:day.getYear();
                var fiscalStart=LocalDate.of(fiscalYear,4,1);
                if (fiscalStart.plusMonths(3).isAfter(day)) fiscalStart=fiscalStart.minusYears(1);
                var period=new FinancialFacts.Period(fiscalStart,fiscalStart,fiscalStart.plusMonths(3),1,FinancialFacts.PeriodKind.QUARTER);
                var bindings=new ArrayList<>(seed.roster.authorized().values());
                var released=now().minusSeconds(5);
                FinancialFacts.Filing firstFiling=null;
                UUID firstFilingId=null;
                UUID expectationId=null;
                for (int i=0;i<bindings.size();i++) {
                    var binding=bindings.get(i);
                    var context=new FinancialFacts.Context(binding.companyId(),binding.issuerId(),"fixture-"+i,FinancialFacts.Sector.INDUSTRIAL,
                            taxonomy.path("version").asText(),FinancialFacts.Scope.CONSOLIDATED,"fixture-regime","INR","fixture-basis");
                    var facts=new ArrayList<>(java.util.List.of(fact(FinancialFacts.Code.OPERATING_REVENUE,1000+i,null,null),
                            fact(FinancialFacts.Code.OUTSTANDING_SHARES,100L,released.minusSeconds(1),"RAW_EFFECTIVE_COMMON")));
                    if(i==0&&!coherent) {
                        var expected=Map.of("context",context,"period",period,"publishedUpper",released,
                                "estimate",fact(FinancialFacts.Code.ORDINARY_PARENT_EARNINGS,1000,null,"RAW_EFFECTIVE_COMMON"));
                        var expectation=HttpRequest.newBuilder(URI.create(root+"/api/v1/financial/expectations"))
                                .header("Authorization","Bearer "+operator).header("Content-Type","application/json")
                                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(expected))).build();
                        var received=http.send(expectation,HttpResponse.BodyHandlers.ofString());
                        assertThat(received.statusCode()).isEqualTo(200);
                        expectationId=UUID.fromString(JSON.readTree(received.body()).path("id").asString());
                        released=now();
                        facts.add(fact(FinancialFacts.Code.ORDINARY_PARENT_EARNINGS,1300,null,"RAW_EFFECTIVE_COMMON"));
                    }
                    var filing=new FinancialFacts.Filing(1,"synthetic-operational","fixture-"+i,1,null,context,period,
                            FinancialFacts.Audit.values()[0],released,released,day,facts);
                    var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/financial/filings"))
                            .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+operator)
                            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(filing))).build();
                    var response=http.send(request,HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).isEqualTo(200);
                    if (i==0) {
                        firstFiling=filing;
                        firstFilingId=UUID.fromString(JSON.readTree(response.body()).path("id").asString());
                    }
                }
                if (synchronizedCut) {
                    gmie.restoreWhileAcquiring();
                    UUID last=null;
                    for (int step=0;step<3;step++) {
                        var stamp=cut.minusSeconds(124-60L*step);
                        assertThat(now()).isBefore(stamp);
                        while (now().isBefore(stamp)) Thread.sleep(5);
                        emit(wire.latest(),stamp,12500+step*100);
                        last=putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",stamp,"revision",1,
                                "indexPoints",3100+step*27));
                    }
                    await(()->seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==150,Duration.ofSeconds(40),"all sources");
                    assertThat(observed(topic,150)).containsExactlyInAnyOrderElementsOf(sql.query(
                            "SELECT id FROM "+seed.table("market_observation"),(rs,n)->rs.getObject(1,UUID.class)));
                    await(()->size(sql,"SELECT count(DISTINCT (subject,variant)) FROM "+ledger
                            +" WHERE family='technical' AND market_cut='"+cut+"' AND known_at IS NOT NULL")>=150,
                            Duration.ofSeconds(90),"all three closed intervals for each listing");
                    await(()->size(sql,"SELECT count(*) FROM "+work+" WHERE kind IN ('LIVE','PRICE','FINANCIAL')")==0,
                            Duration.ofSeconds(75),"automatic obligations drained");
                    assertThat(size(sql,"SELECT count(*) FROM "+seed.table("market_outbox")
                            +" WHERE durable_seen_at IS NOT NULL AND live_calculation_checked AND price_calculation_checked")).isEqualTo(150);
                    var outcomes=seed.table("calculation_work_outcome");
                    assertThat(size(sql,"SELECT count(*) FROM "+outcomes
                            +" WHERE disposition NOT IN ('COMPLETED','SUPERSEDED')")).isZero();
                    assertThat(size(sql,"SELECT count(DISTINCT (subject,variant,market_cut)) FROM "+outcomes
                            +" WHERE kind='LIVE' AND disposition='COMPLETED'")).isEqualTo(250);
                    assertThat(size(sql,"SELECT count(DISTINCT subject) FROM "+outcomes
                            +" WHERE kind='FINANCIAL' AND disposition='COMPLETED'")).isEqualTo(50);
                    assertThat(size(sql,"SELECT count(DISTINCT (subject,market_cut)) FROM "+outcomes
                            +" WHERE kind='PRICE' AND disposition='COMPLETED'")).isEqualTo(150);
                    var combined=gmie.verify(seed,http,root,operator,reader,cut);
                    var original=BasketPackage.verify(app,seed,root,http,reader,operator,combined,cut,last);
                    heartbeat.shutdownNow();
                    app.close();
                    try (var reopened=start(seed.schema,files,settings,context->{},WebApplicationType.SERVLET)) {
                        BasketPackage.resume(reopened,original);
                    }
                    return;
                }
                if (coherent) {
                    measureDecision(seed,wire,http,root,reader,operator,topic,cut,bindings,warmed,app.getBean(io.micrometer.core.instrument.MeterRegistry.class));
                    return;
                }
                final UUID expectation=expectationId;
                await(() -> size(sql,"SELECT count(*) FROM "+ledger+" r CROSS JOIN LATERAL "
                        +"jsonb_array_elements(r.payload#>'{result,values}') m WHERE r.family='fundamental' AND r.known_at IS NOT NULL "
                        +"AND r.input_ids @> '[\"expectation/"+expectation+"\"]'::jsonb "
                        +"AND m#>>'{definition,key}'='earnings_surprise' AND (m->>'value')::numeric=300")>0,
                        Duration.ofSeconds(30),"persisted surprise with original release and expectation lineage");
                long withdrawalStarted=System.nanoTime();
                var withdrawal=HttpRequest.newBuilder(URI.create(root+"/api/v1/financial/expectations/"+expectation))
                        .header("Authorization","Bearer "+operator).DELETE().build();
                assertThat(http.send(withdrawal,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(204);
                assertThat(size(sql,"SELECT count(*) FROM "+ledger+" WHERE input_ids @> '[\"expectation/"+expectation
                        +"\"]'::jsonb AND invalidated_at IS NOT NULL")).isPositive();
                double withdrawalMs=(System.nanoTime()-withdrawalStarted)/1e6;
                emit(wire.latest(),cut.minusSeconds(3),12500);
                await(() -> size(sql,"SELECT count(*) FROM "+ledger+" WHERE family='technical' AND known_at IS NOT NULL")>=150,
                        Duration.ofSeconds(70),"150 automatic technical cuts");
                var snapshotRows=sql.queryForList("SELECT r.payload->'snapshot' AS snapshot,r.input_ids,"
                        +"(o.body#>>'{quote,lastPricePaise}')::int AS last_paise FROM "+ledger+" r JOIN "
                        +seed.table("market_observation")+" o ON o.id=(r.payload#>>'{snapshot,observationId}')::uuid "
                        +"WHERE r.family='technical' AND r.known_at IS NOT NULL AND r.variant LIKE 'MINUTE/%'");
                assertThat(snapshotRows).hasSize(50);
                for (var row:snapshotRows) {
                    var snapshot=JSON.readTree(row.get("snapshot").toString());
                    assertThat(snapshot.path("bookQuality").asString()).isEqualTo("FULL");
                    assertThat(row.get("input_ids").toString()).contains("observation/"+snapshot.path("observationId").asString());
                    checkedSnapshotValue(snapshot,"displayed_bid_shares","shares","4220");
                    checkedSnapshotValue(snapshot,"displayed_ask_orders","orders","660");
                    checkedSnapshotValue(snapshot,"displayed_ask_shares","shares","1440");
                    checkedSnapshotValue(snapshot,"displayed_bid_orders","orders","286510");
                    checkedSnapshotValue(snapshot,"spread_fraction","fraction",new BigDecimal("20")
                            .divide(BigDecimal.valueOf((Integer)row.get("last_paise")),java.math.MathContext.DECIMAL128).toPlainString());
                    checkedSnapshotValue(snapshot,"last_trade_age","seconds","2");
                    checkedSnapshotValue(snapshot,"spread","INR/share","0.20");
                    checkedSnapshotValue(snapshot,"microprice_difference","INR/share","0.05");
                    checkedSnapshotValue(snapshot,"imbalance_five","fraction","0.491166077738515901060070671");
                }
                emit(wire.latest(),now().minusSeconds(2),13000);
                await(() -> size(sql,"SELECT count(DISTINCT subject) FROM "+ledger+" WHERE family='fundamental' AND known_at IS NOT NULL "
                        +"AND payload#>>'{query,listing}' IS NOT NULL")>=50,Duration.ofSeconds(70),"all-50 automatic valuations");
                long correctionStarted=System.nanoTime();
                wire.latest().emit(frame(packet(token(0),cut.getEpochSecond()-2,cut.getEpochSecond()-2,14000,3,155,9,12,0)));
                await(() -> size(sql,"SELECT count(*) FROM "+ledger+" WHERE family='technical' AND known_at IS NOT NULL AND predecessor IS NOT NULL")>=3,
                        Duration.ofSeconds(45),"linked correction for each live timeframe");
                double correctionMs=(System.nanoTime()-correctionStarted)/1e6;
                await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==101,Duration.ofSeconds(30),"Kafka publication");
                var sqlIds=sql.query("SELECT id FROM "+seed.table("market_observation"),(rs,i)->rs.getObject(1,UUID.class));
                assertThat(observed(topic,101)).containsExactlyInAnyOrderElementsOf(sqlIds);
                assertThat(size(sql,"SELECT count(*) FROM "+work+" WHERE terminal IS NOT NULL")).isZero();
                assertThat(size(sql,"SELECT count(*) FROM "+seed.table("market_candle_revision")
                        +" WHERE predecessor IS NOT NULL AND (body->>'closePaise')::int=14000")).isEqualTo(3);
                assertThat(size(sql,"SELECT count(*) FROM "+ledger+" r CROSS JOIN LATERAL jsonb_array_elements(r.payload->'calculations') x "
                        +"WHERE family='technical' AND predecessor IS NOT NULL AND x#>>'{definition,key}'='open_return' "
                        +"AND (x->>'value')::numeric=0.12")).isOne();
                var sample=bindings.getFirst();
                var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/cuts?listing="+sample.listingId()
                        +"&interval=MINUTE&source=LIVE_SNAPSHOT_BAR&market="+cut+"&knownBefore="+now()))
                        .header("Authorization","Bearer "+reader).GET().build();
                assertThat(http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
                var technical=app.getBean("technicalController");
                var limiter=technical.getClass().getDeclaredField("limit");
                limiter.setAccessible(true);
                var permits=(java.util.concurrent.Semaphore)limiter.get(technical);
                permits.acquire(2);
                try {
                    assertThat(http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(429);
                } finally { permits.release(2); }
                System.out.println("SNT04RC1 CHANGE "+JSON.writeValueAsString(Map.of(
                        "correctionMs",correctionMs,"expectedLiveSuccessors",3,"withdrawalReadWitnessMs",withdrawalMs,
                        "explanationUnderContention",429)));
                verifyHistoricalInitializationIdentity(http,root,operator,sample.listingId(),cut);
                wire.latest().emit(frame(packet(token(0),cut.getEpochSecond()-90,cut.getEpochSecond()-90,12000,3,100,9,12,0)));
                await(() -> size(sql,"SELECT count(*) FROM "+ledger+" r CROSS JOIN LATERAL jsonb_array_elements(r.payload->'calculations') x "
                        +"WHERE family='technical' AND predecessor IS NOT NULL AND r.variant LIKE 'MINUTE/%' "
                        +"AND x#>>'{definition,key}'='simple_return' AND abs((x->>'value')::numeric-1.0/6)<0.000000001")>=1,
                        Duration.ofSeconds(45),"late first bar repairs an earlier missing input at a materialized cut");
                await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==102,Duration.ofSeconds(30),"late-bar Kafka publication");
                assertThat(observed(topic,102)).containsExactlyInAnyOrderElementsOf(sql.query("SELECT id FROM "
                        +seed.table("market_observation"),(rs,i)->rs.getObject(1,UUID.class)));

                var revisedAt=now();
                var restated=new FinancialFacts.Filing(1,firstFiling.source(),firstFiling.document(),2,firstFilingId,
                        firstFiling.context(),firstFiling.period(),firstFiling.audit(),revisedAt,revisedAt,day,
                        java.util.List.of(fact(FinancialFacts.Code.OUTSTANDING_SHARES,200L,released.minusSeconds(1),"RAW_EFFECTIVE_COMMON")));
                var revisionRequest=HttpRequest.newBuilder(URI.create(root+"/api/v1/financial/filings"))
                        .header("Authorization","Bearer "+operator).header("Content-Type","application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(restated))).build();
                assertThat(http.send(revisionRequest,HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
                var issuer=firstFiling.context().issuer();
                await(() -> sql.queryForObject("SELECT count(*) FROM "+ledger+" new JOIN "+ledger+" old ON old.id=new.predecessor "
                        +"CROSS JOIN LATERAL jsonb_array_elements(new.payload#>'{result,values}') v "
                        +"CROSS JOIN LATERAL jsonb_array_elements(old.payload#>'{result,values}') p "
                        +"WHERE new.family='fundamental' AND new.subject=? AND new.known_at IS NOT NULL "
                        +"AND v#>>'{definition,key}'='market_cap' AND p#>>'{definition,key}'='market_cap' "
                        +"AND (v->>'value')::numeric=2*(p->>'value')::numeric",Long.class,issuer)>0,
                        Duration.ofSeconds(45),"linked restatement reprices the original market cut");
                var financialMeters=app.getBean(io.micrometer.core.instrument.MeterRegistry.class);
                var pricesAt=now().plusSeconds(3);
                while (now().isBefore(pricesAt)) Thread.sleep(20);
                if (gmie!=null) gmie.restoreWhileAcquiring();
                emit(wire.latest(),pricesAt,13100);
                await(() -> financialMeters.counter("sentinel.financial.prepared","outcome","hit").count()>=49,
                        Duration.ofSeconds(35),"automatic qualified prepared financial reuse");
                await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==152,Duration.ofSeconds(30),"prepared replay publication");
                assertThat(observed(topic,152)).containsExactlyInAnyOrderElementsOf(sql.query("SELECT id FROM "
                        +seed.table("market_observation"),(rs,n)->rs.getObject(1,UUID.class)));
                System.out.println("C3 PREPARED "+JSON.writeValueAsString(Map.of(
                        "hits",financialMeters.counter("sentinel.financial.prepared","outcome","hit").count(),
                        "misses",financialMeters.counter("sentinel.financial.prepared","outcome","miss").count(),
                        "invalidations",financialMeters.counter("sentinel.financial.prepared","outcome","invalidate").count(),
                        "reconciledMarketSources",152)));
                if (gmie!=null) gmie.verify(seed,http,root,operator,reader,null);
                System.out.println("SNT04R/SNT05R PACKAGED 102 exact SQL/Kafka observations, 150 initial technical cuts, "
                        +"50 full durable books with 450 independent values, 50 initial filings, 50 valuation subjects, "
                        +"linked candle corrections, missing-bar repair, linked filing repricing, witnessed earnings surprise, withdrawal and HTTP explanation");
            }
        } finally {
            meters.close();
        }
    }

    private static void verifyHistoricalInitializationIdentity(HttpClient http,String root,String operator,UUID listing,Instant market)
            throws Exception {
        var day=LocalDate.ofInstant(market,History.EXCHANGE_ZONE);
        var knowledge=now();
        var first=diagnostic(http,root,operator,listing,market.toString(),knowledge.toString(),day.minusDays(1));
        var other=diagnostic(http,root,operator,listing,market.toString(),knowledge.toString(),day.minusDays(2));
        assertThat(first.path("variant").asString()).isNotEqualTo(other.path("variant").asString());
        var zone=History.EXCHANGE_ZONE;
        var iso=java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME;
        var replay=diagnostic(http,root,operator,listing,iso.format(market.atZone(zone)),
                iso.format(knowledge.atZone(zone)),day.minusDays(1));
        assertThat(replay.path("revision").asString()).isEqualTo(first.path("revision").asString());
    }

    private static tools.jackson.databind.JsonNode diagnostic(HttpClient http,String root,String operator,UUID listing,
                                                              String market,String known,LocalDate from) throws Exception {
        var body=JSON.writeValueAsBytes(Map.of("listing",listing,"interval","MINUTE","source","LIVE_SNAPSHOT_BAR","from",from,
                "cut",Map.of("market",market,"knowledge",known)));
        var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/cuts")).header("Authorization","Bearer "+operator)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var result=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(200);
        return JSON.readTree(result.body());
    }

    private static void measureDecision(MarketQaSupport seed,FixtureBroker.Socket wire,HttpClient http,String root,
                                        String reader,String operator,String topic,Instant cut,
                                        java.util.List<MarketData.Binding> bindings,boolean warmed,
                                        io.micrometer.core.instrument.MeterRegistry meters) throws Exception {
        var sql=seed.jdbc;
        var expected=bindings.stream().map(MarketData.Binding::listingId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        var witnessed=new java.util.concurrent.ConcurrentHashMap<UUID,Instant>();
        int warmSources=warmed?250:0;
        try (var observer=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var read=observer.submit(()->{
                try(var consumer=reader(topic)) {
                    while(!Thread.currentThread().isInterrupted()&&witnessed.size()<warmSources+50) {
                        for(var event:consumer.poll(Duration.ofMillis(20))) {
                            var id=event.headers().lastHeader("sentinel-observation-id");
                            witnessed.putIfAbsent(UUID.fromString(new String(id.value(),java.nio.charset.StandardCharsets.US_ASCII)),now());
                        }
                    }
                }
            });
            try {
                if (warmed) {
                    emit(wire.latest(),cut.minusSeconds(86400+173),11000);
                    emit(wire.latest(),cut.minusSeconds(86400+113),11100);
                    emit(wire.latest(),cut.minusSeconds(86400+53),11200);
                    emit(wire.latest(),cut.minusSeconds(173),12000);
                    var secondMinute=cut.minusSeconds(113);
                    while (now().isBefore(secondMinute)) Thread.sleep(10);
                    emit(wire.latest(),secondMinute,12200);
                    await(() -> size(sql,"SELECT count(DISTINCT (security_id,bucket_from)) FROM "+seed.table("market_candle_revision")
                                    +" WHERE minutes=1")>=warmSources,Duration.ofSeconds(65),"pre-cut qualified candle population");
                }
                var target=cut.minusSeconds(3);
                assertThat(now()).as("coherent packet generation precedes the boundary").isBefore(target);
                while(now().isBefore(target))Thread.sleep(10);
                var delivered=now();
                emit(wire.latest(),target,12500);
                var deadline=cut.plusSeconds(25);
                String cohort=" FROM "+seed.table("calculation_revision")+" WHERE family='technical'"
                        +" AND variant LIKE 'MINUTE/LIVE_SNAPSHOT_BAR/%' AND market_cut=? AND known_at IS NOT NULL";
                var available=new java.util.HashMap<UUID,Instant>();
                do {
                    sql.query("SELECT subject,min(known_at)"+cohort+" GROUP BY subject",rs->{
                        available.put(rs.getObject(1,UUID.class),rs.getObject(2,java.time.OffsetDateTime.class).toInstant());
                    },cut.atOffset(java.time.ZoneOffset.UTC));
                    if(available.keySet().equals(expected)&&witnessed.size()==warmSources+50)break;
                    Thread.sleep(25);
                } while(now().isBefore(deadline));
                await(() -> size(sql,"SELECT count(DISTINCT subject) FROM "+seed.table("calculation_work_outcome")
                        +" WHERE kind='LIVE' AND variant='1' AND disposition='COMPLETED' AND market_cut='"+cut+"'")>=50,
                        Duration.ofSeconds(5),"coherent terminal accounting");
                Thread.sleep(25);
                var asOf=now().minusMillis(10);
                var terminal=sql.queryForObject("SELECT count(*) FROM "+seed.table("calculation_work_outcome")
                        +" WHERE kind='LIVE' AND variant='1' AND market_cut=? AND disposition NOT IN ('COMPLETED','SUPERSEDED')",
                        Integer.class,cut.atOffset(java.time.ZoneOffset.UTC));
                var withheldOpen=sql.queryForObject("SELECT count(DISTINCT subject)"+cohort
                        +" AND EXISTS (SELECT 1 FROM jsonb_array_elements(payload->'calculations') m"
                        +" WHERE m#>>'{definition,key}'='open_return' AND m->>'value' IS NULL AND m->>'reason'='WARMUP')",
                        Integer.class,cut.atOffset(java.time.ZoneOffset.UTC));
                var qualifiedBook=sql.queryForObject("SELECT count(DISTINCT subject)"+cohort
                        +" AND EXISTS (SELECT 1 FROM jsonb_array_elements(payload#>'{snapshot,measures}') m"
                        +" WHERE m#>>'{definition,key}'='spread' AND abs((m->>'value')::numeric-0.20)<=1e-10)",
                        Integer.class,cut.atOffset(java.time.ZoneOffset.UTC));
                var expectedSeen=sql.query("SELECT id FROM "+seed.table("market_observation"),(rs,n)->rs.getObject(1,UUID.class));
                var decisionSources=sql.query("SELECT id FROM "+seed.table("market_observation")+" WHERE exchange_at=?",
                        (rs,n)->rs.getObject(1,UUID.class),target.atOffset(java.time.ZoneOffset.UTC));
                int qualifiedOpening=0;
                int qualifiedPriorClose=0;
                int qualifiedGap=0;
                if (warmed) {
                    var ordinals=new java.util.HashMap<Long,Integer>();
                    for (int ordinal=0;ordinal<50;ordinal++) ordinals.put(token(ordinal),ordinal);
                    var prices=new java.util.HashMap<UUID,Integer>();
                    for (var binding:bindings) prices.put(binding.listingId(),ordinals.get(binding.token()));
                    var metrics=sql.query("SELECT subject,payload"+cohort,(rs,n)->Map.entry(rs.getObject(1,UUID.class),
                            JSON.readTree(rs.getString(2))),cut.atOffset(java.time.ZoneOffset.UTC));
                    for (var row:metrics) {
                        long offset=prices.get(row.getKey());
                        var results=row.getValue().path("calculations");
                        compareReturn(results,"open_return",12500+offset,12000+offset);
                        qualifiedOpening++;
                        compareReturn(results,"prior_close_return",12500+offset,11200+offset);
                        qualifiedPriorClose++;
                        compareReturn(results,"opening_gap",12000+offset,11200+offset);
                        qualifiedGap++;
                    }
                }
                var stages=sql.queryForList("SELECT r.column1 AS subject,EXTRACT(epoch FROM o.source_available_at-?::timestamptz)*1000 AS sql_ms,"
                        +"EXTRACT(epoch FROM o.generation_seen_at-o.source_available_at)*1000 AS obligation_ms,"
                        +"EXTRACT(epoch FROM o.first_claimed_at-GREATEST(o.market_cut,o.generation_seen_at))*1000 AS queue_ms,"
                        +"EXTRACT(epoch FROM r.input_cut-o.first_claimed_at)*1000 AS pre_freeze_ms,"
                        +"EXTRACT(epoch FROM r.known_at-r.input_cut)*1000 AS calculation_and_persistence_ms,"
                        +"EXTRACT(epoch FROM r.persisted_at-r.input_cut)*1000 AS freeze_to_result_ms,"
                        +"EXTRACT(epoch FROM r.known_at-r.persisted_at)*1000 AS result_to_witness_ms"
                        +" FROM "+seed.table("calculation_work_outcome")+" o JOIN LATERAL (SELECT subject AS column1,input_cut,persisted_at,known_at"
                        +cohort+" AND subject=o.subject ORDER BY known_at LIMIT 1) r ON true"
                        +" WHERE o.kind='LIVE' AND o.variant='1' AND o.market_cut=? AND o.disposition='COMPLETED'",
                        delivered.atOffset(java.time.ZoneOffset.UTC),cut.atOffset(java.time.ZoneOffset.UTC),cut.atOffset(java.time.ZoneOffset.UTC));
                var sample=bindings.getFirst();
                var beforeHttp=System.nanoTime();
                var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/cuts?listing="+sample.listingId()
                        +"&interval=MINUTE&source=LIVE_SNAPSHOT_BAR&market="+cut+"&knownBefore="+asOf))
                        .header("Authorization","Bearer "+reader).GET().build();
                var httpStatus=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                var latencies=new java.util.TreeMap<String,Object>();
                for(String field:java.util.List.of("sql_ms","obligation_ms","queue_ms","pre_freeze_ms","calculation_and_persistence_ms",
                        "freeze_to_result_ms","result_to_witness_ms")) {
                    latencies.put(field,maximum(stages.stream().map(row->row.get(field))
                            .filter(java.util.Objects::nonNull).map(value->((Number)value).doubleValue()).toList()));
                }
                latencies.put("source_to_kafka_ms",maximum(decisionSources.stream().map(witnessed::get).filter(java.util.Objects::nonNull)
                        .map(t->Duration.between(delivered,t).toNanos()/1e6).toList()));
                latencies.put("market_to_complete_witness_ms",maximum(available.values().stream().map(t->Duration.between(cut,t).toNanos()/1e6).toList()));
                latencies.put("explanation_http_ms",(System.nanoTime()-beforeHttp)/1e6);
                var payload=new java.util.LinkedHashMap<String,Object>();
                payload.put("marketCut",cut);payload.put("readKnowledgeCut",asOf);
                payload.put("expected",expected.size());payload.put("witnessed",available.size());payload.put("numericBookSpread",qualifiedBook);payload.put("withheldOpenReturnWarmup",withheldOpen);
                payload.put("terminal",terminal);payload.put("incomplete",expected.size()-available.size());
                payload.put("warmSources",warmSources);payload.put("numericOpenReturn",qualifiedOpening);
                payload.put("numericPriorCloseReturn",qualifiedPriorClose);payload.put("numericOpeningGap",qualifiedGap);
                payload.put("laterThan150msFromCut",available.values().stream().filter(t->t.isAfter(cut.plusMillis(150))).count());
                payload.put("archiveSamples",stages.size());payload.put("http",httpStatus);
                payload.put("sqlSources",expectedSeen.size());payload.put("kafkaSources",witnessed.size());payload.put("maxima",latencies);
                var componentProfile=new java.util.TreeMap<String,Object>();
                for (var timer:meters.find("sentinel.technical.calculation").timers()) {
                    componentProfile.put(timer.getId().getTag("stage"),Map.of("samples",timer.count(),
                            "meanMs",timer.mean(java.util.concurrent.TimeUnit.MILLISECONDS),
                            "maxMs",timer.max(java.util.concurrent.TimeUnit.MILLISECONDS)));
                }
                long checkpointHits=(long)meters.find("sentinel.technical.checkpoint").tag("outcome","hit")
                        .counters().stream().mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
                long suffixBars=(long)meters.find("sentinel.technical.checkpoint.bars").tag("mode","suffix")
                        .counters().stream().mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
                long fullBars=(long)meters.find("sentinel.technical.checkpoint.bars").tag("mode","full")
                        .counters().stream().mapToDouble(io.micrometer.core.instrument.Counter::count).sum();
                int checkpointSubjects=sql.queryForObject("SELECT count(*) FROM "+seed.table("technical_live_checkpoint")
                        +" WHERE candle_interval='MINUTE' AND market_cut=?",Integer.class,cut.atOffset(java.time.ZoneOffset.UTC));
                payload.put("technicalCheckpoints",Map.of("hits",checkpointHits,"suffixBars",suffixBars,
                        "fullReplayBars",fullBars,"currentMinuteCheckpoints",checkpointSubjects));
                payload.put("technicalComponents",componentProfile);
                System.out.println("SNT04RC1 DECISION "+JSON.writeValueAsString(payload));
                assertThat(available.keySet()).isEqualTo(expected);
                assertThat(expectedSeen).hasSize(warmSources+50).containsExactlyInAnyOrderElementsOf(witnessed.keySet());
                assertThat(decisionSources).hasSize(50);
                assertThat(withheldOpen).isEqualTo(warmed?0:50);
                if (warmed) {
                    assertThat(qualifiedOpening).isEqualTo(50);
                    assertThat(qualifiedPriorClose).isEqualTo(50);
                    assertThat(qualifiedGap).isEqualTo(50);
                    assertThat(checkpointSubjects).isEqualTo(50);
                    assertThat(checkpointHits).isGreaterThanOrEqualTo(50);
                    assertThat(suffixBars).isGreaterThanOrEqualTo(50);
                    verifyIndependentBenchmark(http,root,reader,operator,bindings.getFirst(),cut,asOf);
                }
                assertThat(qualifiedBook).isEqualTo(50);
                assertThat(terminal).isZero();
                assertThat(stages).hasSize(50);
                assertThat(httpStatus).isEqualTo(200);
            } finally { read.cancel(true); }
        }
    }

    private static void verifyIndependentBenchmark(HttpClient http,String root,String reader,String operator,
                                                   MarketData.Binding binding,Instant cut,Instant beforeReceive) throws Exception {
        putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",cut.minusSeconds(60),"revision",1,
                "indexPoints",20000));
        var newest=putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",cut,"revision",1,
                "indexPoints",20020));
        assertThat(benchmarkComparison(http,root,reader,binding,cut,beforeReceive).path("reason").asString())
                .isEqualTo("NO_BENCHMARK");
        var available=now();
        var found=benchmarkComparison(http,root,reader,binding,cut,available);
        var ordinal=(binding.token()-token(0))/256;
        var expected=BigDecimal.valueOf(12500+ordinal).divide(BigDecimal.valueOf(12200+ordinal),java.math.MathContext.DECIMAL128)
                .subtract(BigDecimal.ONE).subtract(new BigDecimal("0.001"));
        assertThat(found.path("reason").isNull()).isTrue();
        assertThat(found.path("value").decimalValue()).isCloseTo(expected,
                org.assertj.core.data.Offset.offset(new BigDecimal("1e-10")));
        putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",cut,"revision",2,"predecessor",newest));
        assertThat(benchmarkComparison(http,root,reader,binding,cut,now()).path("reason").asString())
                .isEqualTo("NO_BENCHMARK");
        assertThat(benchmarkComparison(http,root,reader,binding,cut,available)).isEqualTo(found);
        System.out.println("C3 BENCHMARK "+JSON.writeValueAsString(Map.of("numericComparisons",1,
                "beforeReceiptWithheld",1,"afterWithdrawalWithheld",1,"earlierViewPreserved",1)));
    }

    static UUID putBenchmark(HttpClient http,String root,String operator,Map<String,Object> input) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/benchmark-observations"))
                .header("Authorization","Bearer "+operator).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(input))).build();
        var result=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(200);
        return UUID.fromString(JSON.readTree(result.body()).path("id").asString());
    }

    private static tools.jackson.databind.JsonNode benchmarkComparison(HttpClient http,String root,String reader,
                                                                       MarketData.Binding binding,Instant cut,Instant knowledge) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/benchmark-comparison?listing="+binding.listingId()
                +"&interval=MINUTE&market="+cut+"&knownBefore="+knowledge))
                .header("Authorization","Bearer "+reader).GET().build();
        var result=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(200);
        return java.util.stream.StreamSupport.stream(JSON.readTree(result.body()).path("fit").path("values").spliterator(),false)
                .filter(node -> node.path("definition").path("key").asString().equals("relative_benchmark")).findFirst().orElseThrow();
    }

    private static void compareReturn(tools.jackson.databind.JsonNode results,String key,long numerator,long denominator) {
        var measure=java.util.stream.StreamSupport.stream(results.spliterator(),false)
                .filter(node -> node.path("definition").path("key").asString().equals(key)).findFirst().orElseThrow();
        var expected=BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator),java.math.MathContext.DECIMAL128)
                .subtract(BigDecimal.ONE);
        assertThat(measure.path("definition").path("unit").asString()).isEqualTo("fraction");
        assertThat(measure.path("reason").isNull()).isTrue();
        assertThat(measure.path("value").decimalValue()).isCloseTo(expected,
                org.assertj.core.data.Offset.offset(new BigDecimal("1e-10")));
    }

    private static Double maximum(java.util.List<Double> values) {
        return values.stream().max(Double::compare).orElse(null);
    }

    private static void await(java.util.function.BooleanSupplier done,Duration duration,String stage) throws InterruptedException {
        long limit=System.nanoTime()+duration.toNanos();
        while (!done.getAsBoolean() && System.nanoTime()<limit) Thread.sleep(100);
        assertThat(done.getAsBoolean()).as(stage).isTrue();
    }

    private static void checkedSnapshotValue(tools.jackson.databind.JsonNode snapshot,String key,String unit,String expected) {
        var result=java.util.stream.StreamSupport.stream(snapshot.path("measures").spliterator(),false)
                .filter(node -> node.path("definition").path("key").asString().equals(key)).findFirst().orElseThrow();
        assertThat(result.path("definition").path("unit").asString()).isEqualTo(unit);
        assertThat(result.path("reason").isNull()).isTrue();
        assertThat(result.path("value").decimalValue()).isCloseTo(new BigDecimal(expected),
                org.assertj.core.data.Offset.offset(new BigDecimal("1e-10")));
    }

    private static void emit(FixtureBroker.Socket.Link link,Instant time,int cents) {
        for (int i=0;i<50;i++) {
            link.emit(frame(packet(token(i),time.getEpochSecond(),time.getEpochSecond(),cents+i,3,150,9,12,0)));
        }
    }

    private static FinancialFacts.Input fact(FinancialFacts.Code code,long number,Instant at,String basis) {
        return new FinancialFacts.Input(code,BigDecimal.valueOf(number),
                code.dimension()==FinancialFacts.Dimension.SHARES?FinancialFacts.Unit.SHARES:FinancialFacts.Unit.INR,
                0,"reported-fixture",null,null,at,basis,false);
    }

    private static long size(org.springframework.jdbc.core.JdbcTemplate sql,String query) {
        return sql.queryForObject(query,Long.class);
    }
}
