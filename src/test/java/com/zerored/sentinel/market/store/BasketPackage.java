package com.zerored.sentinel.market.store;

import java.net.URI;
import java.net.http.*;
import java.time.Instant;
import java.util.*;

import com.zerored.sentinel.basket.*;
import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.context.ApplicationContext;

import static com.zerored.sentinel.basket.BasketState.*;
import static org.assertj.core.api.Assertions.*;

final class BasketPackage {
    record Pending(UUID original,UUID pending,Request request,Instant before) {}
    private static final tools.jackson.databind.json.JsonMapper JSON=ReferenceFormat.mapper();

    static Pending verify(ApplicationContext app,MarketQaSupport seed,String root,HttpClient http,String reader,
                          String operator,UUID combined,Instant end,UUID last) throws Exception {
        var store=app.getBean(BasketStore.class);
        var start=end.minusSeconds(60);
        var clock=app.getBean(GmieProgress.class);
        var enriched=new Request(Mode.GMIE_SYNTHETIC,combined,start,null);
        var uri=root+"/api/v1/company-intelligence/baskets";
        long begin=System.nanoTime();
        var post=HttpRequest.newBuilder(URI.create(uri)).header("Authorization","Bearer "+operator)
                .header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(enriched))).build();
        var created=http.send(post,HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).describedAs(created.body()).isEqualTo(200);
        var id=UUID.fromString(JSON.readTree(created.body()).path("revision").asString());
        var revision=store.read(id,clock.now());
        var data=revision.state();
        double elapsed=(System.nanoTime()-begin)/1e6;
        var get=HttpRequest.newBuilder(URI.create(uri+"/"+id+"?knownBefore="+clock.now()))
                .header("Authorization","Bearer "+reader).GET().build();
        var received=http.send(get,HttpResponse.BodyHandlers.ofString());
        assertThat(received.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(received.body()).path("state").path("inputs").size()).isEqualTo(50);
        assertThat(data.coverage().get("fullObservedBasket").count()).isEqualTo(50);
        assertThat(data.trends()).hasSize(6);
        assertThat(data.trends().values()).allMatch(p->p.available()==0);
        assertThat(data.attribution().status()).isEqualTo("EXACT");
        assertThat(data.attribution().basket().points()).isEqualByComparingTo("25");
        assertThat(data.attribution().intervalResidual()).isEqualByComparingTo("2");
        assertThat(data.attribution().sectors()).hasSize(3);
        assertThat(data.dependence().status()).isEqualTo("AVAILABLE");
        assertThat(data.dependence().samples()).isEqualTo(2);
        assertThat(data.dependence().axis()).hasSize(54);
        assertThat(data.panelRevisions()).hasSize(153).doesNotHaveDuplicates();
        assertThat(data.inputs()).allMatch(l->l.financial().size()>0&&l.technical().size()==3
                &&l.direct().status().equals("QUALIFIED")&&l.sectorUse().status().equals("QUALIFIED"));
        assertThat(store.read(id,revision.available())).isNull();
        assertThat(store.persist(enriched)).isEqualTo(id);
        System.out.println("SNT07 ALIGNED basketPublished="+revision.available()+" assemblyAndReadMs="+elapsed
                +" indexChange=27 points=25 residual=2 panel=153 axis=54");
        UUID researchPredecessor=null;
        if ("1".equals(System.getenv("SENTINEL_RESEARCH_FIXTURE"))) {
            var market=company(app,end,CompanyIntelligence.Profile.MARKET_ONLY);
            researchPredecessor=store.persist(new Request(Mode.MARKET_ONLY,market,start,null));
            assertThat(store.witness(researchPredecessor)).isTrue();
            var independent=store.read(researchPredecessor,clock.now());
            assertThat(independent.state().profile()).isEqualTo(Mode.MARKET_ONLY);
            // Feed the entitled synthetic revision through a pipe without retaining its payload.
            var process=new ProcessBuilder("python","-m","research.packaged")
                    .redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
            try (var stream=process.getOutputStream()) {
                stream.write(JSON.writeValueAsBytes(Map.of("original",revision,"independent",independent)));
            }
            assertThat(process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
        }
        var correction=PackagedIntelligenceFixture.putBenchmark(http,root,operator,Map.of("interval","MINUTE",
                "marketAt",end.minusSeconds(4),"revision",2,"predecessor",last,"indexPoints",3155));
        var next=company(app,end,CompanyIntelligence.Profile.GMIE_SYNTHETIC);
        assertThatThrownBy(()->store.persist(new Request(Mode.GMIE_SYNTHETIC,next,start,null)))
                .hasMessage("STALE_PREDECESSOR");
        var revised=store.persist(new Request(Mode.GMIE_SYNTHETIC,next,start,id));
        assertThat(store.witness(revised)).isTrue();
        assertThat(store.read(revised,clock.now()).state().attribution().intervalResidual()).isEqualByComparingTo("3");
        PackagedIntelligenceFixture.putBenchmark(http,root,operator,Map.of("interval","MINUTE",
                "marketAt",end.minusSeconds(4),"revision",3,"predecessor",correction));
        var revoked=company(app,end,CompanyIntelligence.Profile.GMIE_SYNTHETIC);
        var withdrawn=store.persist(new Request(Mode.GMIE_SYNTHETIC,revoked,start,revised));
        assertThat(store.witness(withdrawn)).isTrue();
        assertThat(store.read(withdrawn,clock.now()).state().attribution().status()).isEqualTo("NO_BENCHMARK");
        assertThat(store.read(withdrawn,clock.now()).state().attribution().intervalResidual()).isNull();
        assertThat(store.read(id,clock.now()).state().attribution().intervalResidual()).isEqualByComparingTo("2");
        var plain=company(app,end,CompanyIntelligence.Profile.MARKET_ONLY);
        var financial=store.persist(new Request(Mode.FINANCIAL,plain,start,null));
        assertThat(store.witness(financial)).isTrue();
        assertThat(store.read(financial,clock.now()).state().enrichment()).isEqualTo("FINANCIAL_REFERENCES");
        var request=new Request(Mode.MARKET_ONLY,plain,start,researchPredecessor);
        var pending=store.persist(request);
        var before=clock.now();
        assertThat(store.read(pending,before)).isNull();
        var counts=seed.jdbc.queryForList("SELECT kind,disposition,count(*) AS total FROM "+seed.table("calculation_work_outcome")
                +" GROUP BY kind,disposition ORDER BY kind,disposition");
        System.out.println("SNT07 ALIGNED outcomes="+JSON.writeValueAsString(counts));
        return new Pending(id,pending,request,before);
    }

    private static UUID company(ApplicationContext app,Instant end,CompanyIntelligence.Profile profile) {
        var snapshots=app.getBean(CompanySnapshots.class);
        var runtime=app.getBean(GmieRuntime.class);
        var cut=new CompanyIntelligence.Cut(profile,end,MarketQaSupport.witnessedCut(app.getBean(GmieProgress.class)),ForecastHorizon.M5);
        var snapshot=app.getBean(CompanyIntelligence.class).assemble(cut,runtime.installations(),runtime.freshness());
        var id=snapshots.persist(snapshot);
        assertThat(snapshots.witness(id)).isTrue();
        return id;
    }

    static void resume(ApplicationContext app,Pending record) throws Exception {
        var store=app.getBean(BasketStore.class);
        var clock=app.getBean(GmieProgress.class);
        assertThat(store.persist(record.request())).isEqualTo(record.pending());
        assertThat(store.witness(record.pending())).isTrue();
        assertThat(store.read(record.pending(),record.before())).isNull();
        var restored=store.read(record.pending(),clock.now());
        assertThat(restored.state().inputs()).allMatch(l->l.financial().isEmpty()&&l.direct()==null);
        assertThat(store.read(record.original(),clock.now()).state().attribution().intervalResidual()).isEqualByComparingTo("2");
        var plan=app.getBean(GmieRuntime.class).installations().getFirst();
        assertThat(clock.revoke(plan)).isTrue();
        assertThat(store.read(record.original(),clock.now())).isNull();
        assertThat(store.read(record.pending(),clock.now())).isNotNull();
        // A newly witnessed withdrawal affects only a new input cut.
        var heavy=restored.state().attribution().companies().stream()
                .max(Comparator.comparing(BasketMath.Name::weight)).orElseThrow();
        var lost=restored.state().inputs().stream().filter(l->l.listing().equals(heavy.input().listing()))
                .findFirst().orElseThrow();
        var withdrawal=app.getBean(com.zerored.sentinel.intelligence.SourceWithdrawals.class);
        assertThat(withdrawal.withdraw(com.zerored.sentinel.intelligence.SourceWithdrawals.Kind.MARKET,lost.end().revision())).isTrue();
        var jdbc=app.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
        var schema=app.getBean(com.zerored.sentinel.config.SentinelSettings.class).storage().schema();
        var next=company(app,restored.state().cut().market(),CompanyIntelligence.Profile.MARKET_ONLY);
        var partial=store.persist(new Request(Mode.MARKET_ONLY,next,record.request().start(),record.pending()));
        assertThat(store.witness(partial)).isTrue();
        var latest=store.read(partial,clock.now()).state();
        assertThat(latest.attribution().status()).isEqualTo("PARTIAL");
        assertThat(latest.attribution().basket().available()).isEqualTo(49);
        assertThat(latest.coverage().get("anchor").count()).isEqualTo(49);
        assertThat(latest.attribution().basket().breadth().missingWeight().doubleValue())
                .isCloseTo(heavy.weight().doubleValue(),within(1e-15));
        assertThat(latest.attribution().basket().points()).isEqualByComparingTo(
                java.math.BigDecimal.valueOf(25).subtract(heavy.points()));
        assertThat(store.read(record.pending(),clock.now()).state().attribution().basket().available()).isEqualTo(50);
        PackagedIntelligenceFixture.await(()->jdbc.queryForObject("SELECT count(DISTINCT (kind,variant)) FROM "+schema+
                        ".calculation_work_outcome WHERE source_id=? AND recorded_at>(SELECT available_at FROM "+schema+
                        ".analytical_source_withdrawal WHERE source_id=? AND source_kind='MARKET') AND disposition='COMPLETED'",
                        Integer.class,lost.end().revision(),lost.end().revision())==4,
                java.time.Duration.ofSeconds(30),"LIVE 1/5/15 and PRICE all acknowledge the repeated source");
        System.out.println("SNT07 ALIGNED afterWithdrawal=49 missingWeight="+heavy.weight()
                +" partialPoints="+latest.attribution().basket().points());
        System.out.println("SNT07 BASKET 150 exact observations, 3 profiles, correction, withdrawal, restart and revocation");
    }
}
