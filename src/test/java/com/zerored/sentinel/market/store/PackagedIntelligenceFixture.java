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
        var meters=new SimpleMeterRegistry();
        try (var seed=new MarketQaSupport(files); var http=HttpClient.newHttpClient()) {
            seed.journal.disarm(seed.stream);
            assertThat(seed.journal.release(seed.lease)).isTrue();
            Instant now=now();
            Instant cut=Instant.ofEpochSecond(now.getEpochSecond()/900*900);
            Instant sessionFrom=cut.minusSeconds(900);
            var day=LocalDate.ofInstant(cut,History.EXCHANGE_ZONE);
            var proof=seed.roster.calendar();
            var edition=new MarketCalendar.Edition(1,Scope.SYNTHETIC,proof.id(),proof.version(),proof.zone(),proof.evidence(),
                    day.minusDays(1).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),
                    day.plusDays(2).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),sessionFrom.minusSeconds(10),now.plusSeconds(3600),
                    java.util.List.of(new MarketCalendar.Window(MarketData.Phase.SPECIAL_CONTINUOUS,sessionFrom,cut.plusSeconds(5400))));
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
            try (var app=start(seed.schema,files,settings,adapter,WebApplicationType.SERVLET);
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
                for (int i=0;i<bindings.size();i++) {
                    var binding=bindings.get(i);
                    var context=new FinancialFacts.Context(binding.companyId(),binding.issuerId(),"fixture-"+i,FinancialFacts.Sector.INDUSTRIAL,
                            taxonomy.path("version").asText(),FinancialFacts.Scope.CONSOLIDATED,"fixture-regime","INR","fixture-basis");
                    var filing=new FinancialFacts.Filing(1,"synthetic-operational","fixture-"+i,1,null,context,period,
                            FinancialFacts.Audit.values()[0],released,released,day,
                            java.util.List.of(fact(FinancialFacts.Code.OPERATING_REVENUE,1000+i,null,null),
                                    fact(FinancialFacts.Code.OUTSTANDING_SHARES,100L,released.minusSeconds(1),"RAW_EFFECTIVE_COMMON")));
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
                wire.latest().emit(frame(packet(token(0),cut.getEpochSecond()-2,cut.getEpochSecond()-2,14000,3,155,9,12,0)));
                await(() -> size(sql,"SELECT count(*) FROM "+ledger+" WHERE family='technical' AND known_at IS NOT NULL AND predecessor IS NOT NULL")>=3,
                        Duration.ofSeconds(45),"linked correction for each live timeframe");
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
                System.out.println("SNT04R/SNT05R PACKAGED 102 exact SQL/Kafka observations, 150 initial technical cuts, "
                        +"50 full durable books with 450 independent values, 50 initial filings, 50 valuation subjects, "
                        +"linked candle corrections, missing-bar repair, linked filing repricing and HTTP explanation");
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
                basis==null?FinancialFacts.Unit.INR:FinancialFacts.Unit.SHARES,0,"reported-fixture",null,null,at,basis,false);
    }

    private static long size(org.springframework.jdbc.core.JdbcTemplate sql,String query) {
        return sql.queryForObject(query,Long.class);
    }
}
