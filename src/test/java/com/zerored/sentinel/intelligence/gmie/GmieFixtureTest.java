package com.zerored.sentinel.intelligence.gmie;

import static com.zerored.sentinel.intelligence.gmie.GmieFixtureClient.Status.*;
import static com.zerored.sentinel.intelligence.gmie.GmieFixtureClient.Target.*;
import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class GmieFixtureTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final Instant CUT=Instant.parse("2025-01-03T14:00:00Z");
    private static final Instant RECEIPT_TIME=CUT.plusSeconds(2);
    private static final Instant EXPIRY=CUT.plusSeconds(240);
    private static final String ATTEMPT="invented-attempt";
    private static final String BEARER="a".repeat(43);
    private static final String SCOPE="fixture-scope";
    private static final String EDITION="00000000-0000-4000-8000-000000000006";
    private static final String RECIPIENT="fixture-constituent-reader";
    private static final String POLICY="fixture-policy";

    @TempDir Path temporary;

    @Test
    void pinnedV1ExampleRetainsWithdrawalsAndRequiresAnExclusiveConsumerReceipt() throws Exception {
        var request=request(GmieWire.V1,SCOPE,Map.of("invented-company",COMPANY),false);
        var body=golden("constituent-intelligence-v1.json");
        var result=GmieFixtureClient.accept(request,body,RECEIPT_TIME);
        assertThat(result.status()).isEqualTo(GmieFixtureClient.Status.RECEIVED);
        assertThat(result.receipt().frame().rows()).singleElement().satisfies(row -> {
            assertThat(row.state()).isEqualTo("WITHDRAWAL");
            assertThat(row.predecessor()).isEqualTo("invented-previous-assessment");
        });
        assertThat(result.receipt().availableAtRequestedCut()).isFalse();
        assertThat(result.receipt().visibleAt(RECEIPT_TIME)).isFalse();
        assertThat(result.receipt().visibleAt(RECEIPT_TIME.plusNanos(1))).isTrue();
        assertThat(result.receipt().visibleAt(EXPIRY)).isFalse();
        var json=new String(body,StandardCharsets.UTF_8);
        var duplicate="{\"schema\":\"extra\","+json.substring(json.indexOf('{')+1);
        assertThat(GmieFixtureClient.accept(request,duplicate.getBytes(StandardCharsets.UTF_8),RECEIPT_TIME).status())
                .isEqualTo(MALFORMED);
        var tampered=json.replace("invented-previous-assessment","invented-other-assessment");
        assertThat(GmieFixtureClient.accept(request,tampered.getBytes(StandardCharsets.UTF_8),RECEIPT_TIME).status())
                .isEqualTo(MALFORMED);
        var foreign=request(GmieWire.V1,SCOPE,Map.of("other-company",COMPANY),false);
        assertThat(GmieFixtureClient.accept(foreign,body,RECEIPT_TIME).status()).isEqualTo(INCOMPATIBLE);
    }

    @Test
    void v2SeparatesMetadataPermissionAndRejectsTheExactDecisionBoundary() throws Exception {
        var metadata=request(GmieWire.V2,EDITION,Map.of(),false);
        var numeric=request(GmieWire.V2,EDITION,Map.of(),true);
        var quoteTime=CUT.minusNanos(1);
        var common=Map.of("calendarVersion","fixture-calendar","definition","fixture-definition","role","CURRENT_MARKET");

        var disclosed=new LinkedHashMap<>(common);
        disclosed.putAll(Map.of("value","12.34","unit","POINTS","basis","INDEX_LEVEL"));
        var coverage=new GmieWire.Row("COVERAGE","unbound-intelligence-categories",EDITION,null,"UNAVAILABLE",
                Map.of("kind","COMPANY_SECTOR_RELATIONSHIP"),List.of());
        var valid=golden("constituent-intelligence-v2-metadata.json");
        assertThat(GmieFixtureClient.accept(metadata,valid,RECEIPT_TIME).status()).isEqualTo(GmieFixtureClient.Status.RECEIVED);
        assertThat(GmieFixtureClient.accept(metadata,wire(numeric,List.of(quote(disclosed,quoteTime,"QUALIFIED"),coverage)),RECEIPT_TIME).status())
                .isEqualTo(INCOMPATIBLE);
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(quote(disclosed,quoteTime,"QUALIFIED"),coverage)),RECEIPT_TIME).status())
                .isEqualTo(GmieFixtureClient.Status.RECEIVED);
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(quote(disclosed,quoteTime,"SESSION_CLOSED"),coverage)),RECEIPT_TIME).status())
                .isEqualTo(INCOMPATIBLE);
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(quote(disclosed,CUT,"QUALIFIED"),coverage)),RECEIPT_TIME).status())
                .isEqualTo(INCOMPATIBLE);
        for (var field:List.of("definition","unit","basis","calendarVersion","role")) {
            var wrong=new LinkedHashMap<>(disclosed);
            wrong.put(field,"other");
            assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(quote(wrong,quoteTime,"QUALIFIED"))),
                    RECEIPT_TIME).status()).as(field).isEqualTo(INCOMPATIBLE);
        }
        var original=quote(disclosed,quoteTime,"QUALIFIED");
        var otherInstrument=new GmieWire.Row(original.family(),"different-instrument-cell",original.revision(),
                original.predecessor(),original.state(),original.fields(),original.evidence());
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(otherInstrument)),RECEIPT_TIME).status())
                .isEqualTo(INCOMPATIBLE);
        var old=quote(disclosed,CUT.minusSeconds(31),"QUALIFIED");
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(old)),RECEIPT_TIME).status()).isEqualTo(INCOMPATIBLE);
        var reversed=new LinkedHashMap<>(original.evidence().getFirst().clocks());
        reversed.put("received",quoteTime.minusSeconds(1).toString());
        var badEvidence=new GmieWire.Evidence(original.revision(),null,List.of(),quoteTime.toString(),reversed);
        var contradictory=new GmieWire.Row(original.family(),original.subject(),original.revision(),null,original.state(),
                original.fields(),List.of(badEvidence));
        assertThat(GmieFixtureClient.accept(numeric,wire(numeric,List.of(contradictory)),RECEIPT_TIME).status())
                .isEqualTo(INCOMPATIBLE);
        assertThat(GmieFixtureClient.accept(new GmieFixtureClient.Request(metadata.plan(),CUT,30,ATTEMPT),valid,RECEIPT_TIME).status())
                .isEqualTo(UNSUPPORTED_HORIZON);
    }

    @Test
    void rejectsReplayAcrossHorizonsOfTheSamePlan() {
        var targets=Map.of("invented-company",COMPANY);
        var plan=new GmieFixtureClient.Plan(UUID.randomUUID(),GmieWire.V1,RECIPIENT,POLICY,SCOPE,
                Set.of(5,15),targets,Map.of(),EXPIRY);
        var shortRequest=new GmieFixtureClient.Request(plan,CUT,5,ATTEMPT);
        var longRequest=new GmieFixtureClient.Request(plan,CUT,15,ATTEMPT);
        var response=GmieFixtureClient.accept(longRequest,wire(longRequest,targets(targets)),RECEIPT_TIME);
        assertThat(response.receipt()).isNotNull();
        assertThat(GmieFixtureCohort.assess(targets,List.of(shortRequest),Map.of(plan.id(),response),
                RECEIPT_TIME.plusSeconds(1)).targets()).containsEntry("invented-company",GmieFixtureCohort.State.CONFLICTING);
    }

    @Test
    void countsAllFiftyExactTargetsAndSeparatelyQualifiedSectorsWithoutInferringSnapshot() {
        var first=new LinkedHashMap<String,GmieFixtureClient.Target>();
        var second=new LinkedHashMap<String,GmieFixtureClient.Target>();
        for (int company=1;company<=50;company++) {
            (company<=25?first:second).put("invented-company-"+company,COMPANY);
        }
        first.put("invented-sector-a",SECTOR);
        second.put("invented-sector-b",SECTOR);
        var expected=new LinkedHashMap<>(first);
        expected.putAll(second);
        var pageA=request(GmieWire.V1,SCOPE,first,false);
        var pageB=request(GmieWire.V1,SCOPE,second,false);
        var a=GmieFixtureClient.accept(pageA,wire(pageA,targets(first)),RECEIPT_TIME);
        var b=GmieFixtureClient.accept(pageB,wire(pageB,targets(second)),RECEIPT_TIME.plusSeconds(1));
        var replies=Map.of(pageA.plan().id(),a,pageB.plan().id(),b);
        var all=GmieFixtureCohort.assess(expected,List.of(pageA,pageB),replies,RECEIPT_TIME.plusSeconds(2));
        assertThat(List.of(all.expectedCompanies(),all.requestedCompanies(),all.returnedCompanies(),all.qualifiedCompanies()))
                .containsExactly(50,50,50,50);
        assertThat(all.qualifiedSectors()).isEqualTo(2);
        assertThat(all.crossPlanSnapshotProven()).isFalse();
        var partial=GmieFixtureCohort.assess(expected,List.of(pageA,pageB),Map.of(pageA.plan().id(),a),RECEIPT_TIME.plusSeconds(2));
        assertThat(partial.qualifiedCompanies()).isEqualTo(25);
        assertThat(partial.targets().get("invented-company-50")).isEqualTo(GmieFixtureCohort.State.MISSING);
        var late=GmieFixtureCohort.assess(expected,List.of(pageA,pageB),replies,CUT);
        assertThat(late.qualifiedCompanies()).isZero();
        assertThat(late.targets().get("invented-company-50")).isEqualTo(GmieFixtureCohort.State.STALE);
    }

    @Test
    void loopbackHttpsUsesTheExactRequestAndBoundsThrottlingAndResponseSize() throws Exception {
        var request=request(GmieWire.V1,SCOPE,Map.of("invented-company",COMPANY),false);
        var tls=tls();
        var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        var observed=new AtomicReference<List<String>>();
        var mode=new AtomicReference<>("ok");
        var fixture=golden("constituent-intelligence-v1.json");
        server.createContext("/v1/operational/constituents/intelligence",exchange -> {
            try (exchange) {
                observed.set(List.of(exchange.getRequestMethod(),exchange.getRequestURI().getRawQuery(),
                        exchange.getRequestHeaders().getFirst("Authorization")));
                exchange.getResponseHeaders().add("Content-Type","application/json");
                if (mode.get().equals("throttle")) {
                    exchange.getResponseHeaders().add("Retry-After","2");
                    exchange.sendResponseHeaders(429,-1);
                } else if (mode.get().equals("denied")) {
                    exchange.sendResponseHeaders(403,-1);
                } else {
                    var body=mode.get().equals("large")?new byte[GmieWire.MAX_BYTES+1]:fixture;
                    exchange.sendResponseHeaders(200,body.length);
                    exchange.getResponseBody().write(body);
                }
            }
        });
        server.start();
        try (var client=new GmieFixtureClient(URI.create("https://127.0.0.1:"+server.getAddress().getPort()),tls,
                Clock.fixed(RECEIPT_TIME,ZoneOffset.UTC),Duration.ofSeconds(4),1)) {
            assertThat(client.collect(request,BEARER).status()).isEqualTo(GmieFixtureClient.Status.RECEIVED);
            assertThat(observed.get()).containsExactly("GET",
                    "schema=gmie-intelligence-v1&plan="+request.plan().id()
                            +"&decision=2025-01-03T14%3A00%3A00Z&horizon=5&attempt=invented-attempt","Bearer "+BEARER);
            mode.set("throttle");
            var throttled=client.collect(request,BEARER);
            assertThat(throttled.status()).isEqualTo(THROTTLED);
            assertThat(throttled.retryNotBefore()).isEqualTo(RECEIPT_TIME.plusSeconds(2));
            mode.set("denied");
            assertThat(client.collect(request,BEARER).status()).isEqualTo(DENIED);
            mode.set("large");
            assertThat(client.collect(request,BEARER).status()).isEqualTo(MALFORMED);
        } finally {
            server.stop(0);
        }
        assertThatIllegalArgumentException().isThrownBy(() -> new GmieFixtureClient(URI.create("https://192.0.2.1:443"),
                tls,Clock.systemUTC(),Duration.ofSeconds(1),1));
    }

    private SSLContext tls() throws Exception {
        var storePath=temporary.resolve("fixture.p12");
        var password="synthetic-fixture";
        var tool=Path.of(System.getProperty("java.home"),"bin","keytool").toString();
        var log=temporary.resolve("keytool.log");
        var process=new ProcessBuilder(tool,"-genkeypair","-alias","fixture","-storetype","PKCS12","-keystore",
                storePath.toString(),"-storepass",password,"-keyalg","RSA","-keysize","2048","-dname","CN=127.0.0.1",
                "-ext","SAN=ip:127.0.0.1","-validity","2","-noprompt").redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertThat(process.waitFor(15,TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).withFailMessage(Files.readString(log)).isZero();
        var store=KeyStore.getInstance("PKCS12");
        try (var bytes=Files.newInputStream(storePath)) { store.load(bytes,password.toCharArray()); }
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,password.toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var context=SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(),trust.getTrustManagers(),null);
        return context;
    }

    private static List<GmieWire.Row> targets(Map<String,GmieFixtureClient.Target> targets) {
        return targets.entrySet().stream().map(target -> new GmieWire.Row(target.getValue().name(),target.getKey(),
                "assessment-"+target.getKey(),null,"QUALIFIED",Map.of("authorityVersion","invented-ref-1",
                "effectiveMembership","MEMBER","decisionMembership","MEMBER","coverageSufficient","true"),
                List.of(new GmieWire.Evidence("invented-ref-1",null,List.of(),CUT.minusSeconds(1).toString(),Map.of())))).toList();
    }

    private static GmieWire.Row quote(Map<String,String> fields,Instant known,String state) {
        var time=known.toString();
        return new GmieWire.Row("GLOBAL_CONTEXT","invented-quote","revision-1",null,state,fields,
                List.of(new GmieWire.Evidence("revision-1",null,List.of(),time,
                        Map.of("source",time,"generated",time,"received",time,"committed",time))));
    }

    private static GmieFixtureClient.Request request(String schema,String scope,Map<String,GmieFixtureClient.Target> targets,
                                                    boolean numeric) {
        var plan=new GmieFixtureClient.Plan(UUID.randomUUID(),schema,RECIPIENT,POLICY,scope,Set.of(5),targets,
                GmieWire.V2.equals(schema)?Map.of("invented-quote",new GmieFixtureClient.QuoteAuthority(
                        "fixture-dataset","fixture-index","fixture-definition","POINTS","INDEX_LEVEL","fixture-calendar",
                        "CURRENT_MARKET",Duration.ofSeconds(30),Set.of(5),numeric)):Map.of(),EXPIRY);
        return new GmieFixtureClient.Request(plan,CUT,5,ATTEMPT);
    }

    private static byte[] wire(GmieFixtureClient.Request request,List<GmieWire.Row> rows) {
        var plan=request.plan();
        var state=GmieWire.V2.equals(plan.schema())?GmieWire.State.DEGRADED:GmieWire.State.AVAILABLE;
        var id=GmieWire.decisionId(plan.schema(),"SYNTHETIC","CONSTITUENT_ENGINE",RECIPIENT,POLICY,CUT.toString(),
                "MINUTES:"+request.minutes(),null,plan.scope());
        return JSON.writeValueAsBytes(new GmieWire.Frame(plan.schema(),"SYNTHETIC","CONSTITUENT_ENGINE",RECIPIENT,POLICY,
                "NIFTY",CUT.toString(),"MINUTES:"+request.minutes(),null,plan.scope(),id,GmieWire.assessmentId(id,state,EXPIRY.toString(),rows),
                ATTEMPT,CUT.plusSeconds(1).toString(),EXPIRY.toString(),state,rows));
    }

    private static byte[] golden(String file) throws Exception {
        try (var body=GmieFixtureTest.class.getResourceAsStream("/gmie/"+file)) {
            return java.util.Objects.requireNonNull(body).readAllBytes();
        }
    }

}
