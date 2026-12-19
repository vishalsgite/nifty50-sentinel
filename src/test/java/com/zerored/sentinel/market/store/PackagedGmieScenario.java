package com.zerored.sentinel.market.store;

import com.sun.net.httpserver.HttpsServer;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQueryService;

import static org.assertj.core.api.Assertions.*;

final class PackagedGmieScenario implements AutoCloseable {
    private static final tools.jackson.databind.json.JsonMapper JSON=ReferenceFormat.mapper();
    private final HttpsServer server;
    private final AtomicBoolean online=new AtomicBoolean();
    private final AtomicInteger unavailable=new AtomicInteger();
    private final List<GmieInstallation> installations;

    PackagedGmieScenario(MarketQaSupport seed,Map<String,Object> settings,Path files,String reader,String operator) throws Exception {
        var references=seed.context.getBean(ReferenceQueryService.class);
        var authority=references.universe(references.cut(ReferenceData.Scope.SYNTHETIC,null,null));
        installations=GmieOperationalFixture.plans(authority,MarketQaSupport.now().plusSeconds(900));
        var plans=files.resolve("gmie-configuration.json");
        Files.write(plans,JSON.writeValueAsBytes(installations));
        var key=files.resolve("gmie-loopback.p12");
        var password=UUID.randomUUID().toString();
        var token=UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
        server=GmieOperationalFixture.https(key,password);
        server.createContext("/v1/operational/constituents/intelligence",exchange->{
            try (exchange) {
                if (!("Bearer "+token).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(401,-1);
                    return;
                }
                if (!online.get()) {
                    unavailable.incrementAndGet();
                    exchange.sendResponseHeaders(503,-1);
                    return;
                }
                var parameters=new LinkedHashMap<String,String>();
                for (var element:exchange.getRequestURI().getRawQuery().split("&")) {
                    var parts=element.split("=",2);
                    parameters.put(parts[0],URLDecoder.decode(parts[1],StandardCharsets.UTF_8));
                }
                var selected=installations.stream().filter(i->i.plan().id().toString().equals(parameters.get("plan"))).findFirst().orElseThrow();
                var request=new GmieFixtureClient.Request(selected.plan(),Instant.parse(parameters.get("decision")),
                        Integer.parseInt(parameters.get("horizon")),parameters.get("attempt"));
                var body=GmieOperationalFixture.response(selected,request,MarketQaSupport.now(),List.of());
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        settings.putAll(Map.ofEntries(Map.entry("sentinel.gmie.enabled",true),
                Map.entry("sentinel.gmie.origin","https://127.0.0.1:"+server.getAddress().getPort()),
                Map.entry("sentinel.gmie.ssl-bundle","gmie-fixture"),
                Map.entry("spring.ssl.bundle.jks.gmie-fixture.truststore.location",key.toUri().toString()),
                Map.entry("spring.ssl.bundle.jks.gmie-fixture.truststore.password",password),
                Map.entry("spring.ssl.bundle.jks.gmie-fixture.truststore.type","PKCS12"),
                Map.entry("sentinel.gmie.plans-file",plans.toString()),
                Map.entry("sentinel.gmie.refresh","PT10S"),Map.entry("sentinel.gmie.freshness","PT90S"),
                Map.entry("sentinel.company-state.enabled",true),
                Map.entry("sentinel.company-state.operator-bearer",operator),
                Map.entry("sentinel.access.read-bearer",reader),Map.entry("SENTINEL_GMIE_TOKEN_FIXTURE",token)));
    }

    void restoreWhileAcquiring() {
        assertThat(unavailable.get()).isPositive();
        online.set(true);
    }

    UUID verify(MarketQaSupport seed,HttpClient http,String root,String operator,String reader,Instant aligned) throws Exception {
        var progress=seed.context.getBean(GmieProgress.class);
        long limit=System.nanoTime()+Duration.ofSeconds(35).toNanos();
        while (System.nanoTime()<limit&&installations.stream().anyMatch(plan->
                progress.latest(plan,5,MarketQaSupport.now(),MarketQaSupport.now(),Duration.ofSeconds(90)).frame()==null)) {
            Thread.sleep(100);
        }
        var cut=MarketQaSupport.now();
        var state=new CompanyIntelligence.Cut(CompanyIntelligence.Profile.GMIE_SYNTHETIC,aligned==null?cut:aligned,cut,ForecastHorizon.M5);
        var payload=HttpRequest.newBuilder(URI.create(root+"/api/v1/company-intelligence/cuts"))
                .header("Authorization","Bearer "+operator).header("Content-Type","application/json")
                .timeout(Duration.ofSeconds(75)).POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(state))).build();
        var created=http.send(payload,HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).describedAs("company cut %s",created.body()).isEqualTo(200);
        String revision=JSON.readTree(created.body()).path("revision").asString();
        var request=HttpRequest.newBuilder(URI.create(root+"/api/v1/company-intelligence/cuts/"+revision+
                "?knownBefore="+MarketQaSupport.now())).header("Authorization","Bearer "+reader).GET().build();
        var stored=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(stored.statusCode()).isEqualTo(200);
        var data=JSON.readTree(stored.body()).path("state");
        assertThat(data.path("companies").size()).isEqualTo(50);
        assertThat(data.path("coverage").path("directStates").path("QUALIFIED").asInt()).isEqualTo(50);
        assertThat(data.path("coverage").path("sectorStates").path("QUALIFIED").asInt())
                .isEqualTo(data.path("coverage").path("expectedSectors").asInt());
        assertThat(data.path("coverage").path("crossPlanSnapshotProven").asBoolean()).isFalse();
        int prices=0, technical=0, financial=0;
        for (var company:data.path("companies")) {
            if (aligned!=null) {
                var features=company.path("technical");
                assertThat(features.size()).describedAs(company.path("timeframes").toString()).isEqualTo(3);
                for (String frame:List.of("MINUTE","FIVE_MINUTES","FIFTEEN_MINUTES")) {
                    var item=features.path(frame);
                    assertThat(Instant.parse(item.path("market").asString())).isEqualTo(aligned);
                    assertThat(item.path("numerical").asInt()).isPositive();
                    assertThat(item.path("withheld").isEmpty()).isFalse();
                }
                assertThat(company.path("financial").isEmpty()).isFalse();
                assertThat(company.path("anchorState").asString()).isEqualTo("ELIGIBLE");
            }
            if ("QUALIFIED".equals(company.path("marketState").asString())) prices++;
            if (company.path("technical").isEmpty()) {
                assertThat(company.path("technicalState").asString()).isEqualTo("WITHHELD");
            } else technical++;
            if (company.path("financial").isEmpty()) {
                assertThat(company.path("financialState").asString()).isEqualTo("WITHHELD");
            } else financial++;
        }
        assertThat(prices).isEqualTo(50);

        if (aligned!=null) System.out.println("SNT07 ALIGNED "+aligned+" "+cut+" "+data.path("coverage").path("dimensions"));
        var pending=seed.jdbc.queryForObject("SELECT count(*) FROM "+seed.table("gmie_fixture_request")+" WHERE status='STORED'",Integer.class);
        System.out.println("SNT06R PACKAGED "+JSON.writeValueAsString(Map.of(
                "qualifiedCompanies",50,"qualifiedSectors",data.path("coverage").path("expectedSectors").asInt(),
                "prices",prices,"technical",technical,"financial",financial,"upstream503",unavailable.get(),"pendingWitness",pending)));
        return UUID.fromString(revision);
    }

    @Override public void close() { server.stop(0); }
}
