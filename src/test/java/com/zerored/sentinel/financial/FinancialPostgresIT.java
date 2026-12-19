package com.zerored.sentinel.financial;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialFixture.*;
import static org.assertj.core.api.Assertions.*;

class FinancialPostgresIT {
    private static final String SOURCE="synthetic-fixture";
    private static final tools.jackson.databind.json.JsonMapper JSON=ReferenceFormat.mapper();

    @Test void preparedPriceStateReusesOnlyTheActivelyQualifiedPopulation() {
        var url=System.getenv("SENTINEL_INTELLIGENCE_IT_URL");
        if(!ReferenceFormat.matches(url,"jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{4,5}/sentinel_intelligence")) {
            throw new IllegalStateException("Use an owned local intelligence fixture");
        }
        var schema="sentinel_f_"+UUID.randomUUID().toString().replace("-","");
        var settings=Map.<String,Object>of("spring.datasource.url",url,"spring.datasource.username",System.getenv("SENTINEL_INTELLIGENCE_IT_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_INTELLIGENCE_IT_PASSWORD"),
                "sentinel.storage.database","sentinel_intelligence","sentinel.storage.schema",schema,"spring.main.banner-mode","off");
        try (var app=start(settings)) {
            var metrics=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            var store=app.getBean(FinancialStore.class);
            var jdbc=app.getBean(JdbcTemplate.class);
            var tx=new org.springframework.transaction.support.TransactionTemplate(
                    app.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            tx.setReadOnly(true);
            tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var context=context(15,Sector.INDUSTRIAL);
            var period=new Period(LocalDate.of(2024,4,1),LocalDate.of(2024,4,1),LocalDate.of(2024,7,1),1,PeriodKind.QUARTER);
            var now=store.dbNow();
            var initial=store.submit(filing(context,period,1,null,now.minusSeconds(7200),
                    input(Code.OPERATING_REVENUE,600),input(Code.OUTSTANDING_SHARES,100)),now.plusSeconds(600),ignored->{});
            assertThat(store.witness()).isOne();
            var cache=new FinancialPreparedState(2,metrics);
            var listing=UUID.randomUUID();
            var key=new FinancialPreparedState.Key(context,listing,period.endExclusive(),FinancialPeriods.Target.QUARTER,
                    SOURCE,UUID.randomUUID(),now.plusSeconds(600),List.of(),"fixture-policy");
            var market=store.dbNow();
            var earlier=new Cut(market,market);
            var first=tx.execute(ignored -> cache.select(key,earlier,store,true));
            var laterMarket=store.dbNow();
            var fresh=new Cut(laterMarket,laterMarket);
            var second=tx.execute(ignored -> cache.select(key,fresh,store,true));
            assertThat(second.stable()).isSameAs(first.stable());
            var price=new Price(listing,UUID.randomUUID(),context.issuer(),java.math.BigDecimal.valueOf(31),
                    laterMarket.minusSeconds(2),laterMarket.minusSeconds(1),FinancialFixture.CLASS,"fixture-price");
            var maxAge=java.time.Duration.ofSeconds(5);
            var expected=FinancialMath.calculate(FinancialPeriods.witnessed(store.statements(context.issuer(),SOURCE,context,fresh),
                    context,fresh),key.end(),key.target(),fresh,price,maxAge,List.of());
            assertThat(second.stable().reprice(second.shares(),fresh,price,maxAge,List.of())).isEqualTo(expected);
            assertThat(metrics.counter("sentinel.financial.prepared","outcome","hit").count()).isEqualTo(1);

            store.submit(filing(context,period,2,initial.id(),store.dbNow().minusSeconds(1),input(Code.OPERATING_REVENUE,725)),
                    now.plusSeconds(600),ignored->{});
            assertThat(store.witness()).isOne();
            var revisedMarket=store.dbNow();
            var revised=new Cut(revisedMarket,revisedMarket);
            var third=tx.execute(ignored -> cache.select(key,revised,store,true));
            assertThat(third.stable()).isNotSameAs(second.stable());
            assertThat(third.stable().current().value(Code.OPERATING_REVENUE)).isEqualByComparingTo("725");
            assertThat(metrics.counter("sentinel.financial.prepared","outcome","invalidate").count()).isEqualTo(1);

            jdbc.update("UPDATE "+schema+".financial_filing SET retain_until=clock_timestamp() WHERE version=2");
            var expiryMarket=store.dbNow();
            var expired=new Cut(expiryMarket,expiryMarket);
            var fourth=tx.execute(ignored -> cache.select(key,expired,store,true));
            assertThat(fourth.stable().current().value(Code.OPERATING_REVENUE)).isNull();
            assertThat(metrics.counter("sentinel.financial.prepared","outcome","invalidate").count()).isEqualTo(2);
        }
    }

    @Test void historicalValuationPopulationKeepsEarlierAuthorizedCutsAfterInvalidation() {
        var url=System.getenv("SENTINEL_INTELLIGENCE_IT_URL");
        assertThat(url).matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{4,5}/sentinel_intelligence");
        var schema="sentinel_f_"+UUID.randomUUID().toString().replace("-","");
        var settings=Map.<String,Object>of("spring.datasource.url",url,"spring.datasource.username",System.getenv("SENTINEL_INTELLIGENCE_IT_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_INTELLIGENCE_IT_PASSWORD"),
                "sentinel.storage.database","sentinel_intelligence","sentinel.storage.schema",schema,"spring.main.banner-mode","off");
        try (var app=start(settings)) {
            var store=app.getBean(FinancialStore.class);
            var ledger=app.getBean(CalculationLedger.class);
            var jdbc=app.getBean(JdbcTemplate.class);
            var now=store.dbNow();
            var edition=UUID.randomUUID();
            var issuer=UUID.randomUUID();
            var payload=Map.of("referenceEdition",edition.toString(),"result",Map.of("actionEvidence",List.of(),
                    "values",List.of(Map.of("definition",Map.of("key","pe"),"value",12))));
            var prior=ledger.append(new CalculationLedger.Draft("fundamental",issuer,"fixture",now.minusSeconds(60),
                    now.minusSeconds(10),List.of(),payload,null,now.plusSeconds(120)));
            ledger.witnessRevision("fundamental",prior);
            var market=store.dbNow();
            var previous=new Cut(market,market);
            assertThat(store.priorMultiples(issuer,"fixture",edition,List.of(),previous,4)).extracting(ValuationComparisons.Point::revision)
                    .containsExactly(prior.toString());
            jdbc.update("UPDATE "+schema+".calculation_revision SET invalidated_at=clock_timestamp() WHERE id=?",prior);
            assertThat(store.priorMultiples(issuer,"fixture",edition,List.of(),previous,4)).extracting(ValuationComparisons.Point::multiple)
                    .containsExactly(java.math.BigDecimal.valueOf(12));
            assertThat(store.priorMultiples(issuer,"fixture",edition,List.of(),new Cut(market,store.dbNow()),4)).isEmpty();
        }
    }

    @Test void fiftyConcurrentImportsExactReplaysRestatementAndRestart() throws Exception {
        var url=System.getenv("SENTINEL_INTELLIGENCE_IT_URL");
        if(!ReferenceFormat.matches(url,"jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{4,5}/sentinel_intelligence")) {
            throw new IllegalStateException("Use an owned local intelligence fixture");
        }
        var schema="sentinel_f_"+UUID.randomUUID().toString().replace("-","");
        var settings=Map.<String,Object>of("spring.datasource.url",url,"spring.datasource.username",System.getenv("SENTINEL_INTELLIGENCE_IT_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_INTELLIGENCE_IT_PASSWORD"),"sentinel.storage.database","sentinel_intelligence",
                "sentinel.storage.schema",schema,"spring.main.banner-mode","off");
        var selected=context(1,Sector.BANK);
        var fiscal=LocalDate.of(2024,4,1);
        var period=new Period(fiscal,fiscal,fiscal.plusMonths(3),1,PeriodKind.QUARTER);
        Instant market;
        UUID first,successor;
        long importMs,restartMs;
        var timings=new java.util.concurrent.ConcurrentLinkedQueue<Long>();
        try(var app=start(settings);var pool=Executors.newFixedThreadPool(4)) {
            var store=app.getBean(FinancialStore.class);
            var launch=store.dbNow();
            long batchStart=System.nanoTime();
            var uploads=new ArrayList<java.util.concurrent.Future<FinancialStore.Admission>>();
            for(int i=0;i<50;i++) {
                var c=context(i,Sector.values()[i%Sector.values().length]);
                var bytes=filing(c,period,1,null,launch.minusSeconds(3600),input(Code.OPERATING_REVENUE,500+i),
                        input(Code.ASSETS,1_500+i),input(Code.LIABILITIES,701+i),input(Code.EQUITY,799));
                uploads.add(pool.submit(()->{
                    long started=System.nanoTime();
                    var admitted=store.submit(bytes,launch.plusSeconds(3600),ignored->{});
                    timings.add(System.nanoTime()-started);
                    return admitted;
                }));
            }
            for(var upload:uploads)assertThat(upload.get().status()).isEqualTo("ADMITTED");
            importMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-batchStart);
            first=uploads.get(1).get().id();
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(store.dbNow(),store.dbNow()))).isEmpty();
            assertThat(store.witness()).isEqualTo(50);
            var found=store.statements(selected.issuer(),SOURCE,selected,new Cut(store.dbNow(),store.dbNow())).getFirst();
            assertThat(found.fact(Code.OPERATING_REVENUE).normalized()).isEqualByComparingTo("501");
            var release=found.fact(Code.OPERATING_REVENUE).publicationUpper();
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(release,store.dbNow()))).isEmpty();
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(release.minusNanos(1000),store.dbNow()))).isEmpty();
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(release.plusNanos(1000),store.dbNow()))).hasSize(1);
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(found.fact(Code.ASSETS).knownAt(),
                    found.fact(Code.ASSETS).knownAt()))).isEmpty();
            byte[] replay=filing(selected,period,1,null,launch.minusSeconds(3600),input(Code.OPERATING_REVENUE,501),
                    input(Code.ASSETS,1501),input(Code.LIABILITIES,702),input(Code.EQUITY,799));
            assertThat(store.submit(replay,launch.plusSeconds(3600),ignored->{}).id()).isEqualTo(first);
            var reject=filing(selected,period,2,first,store.dbNow(),input(Code.ASSETS,8000));
            assertThatThrownBy(()->store.submit(reject,launch.plusSeconds(3600),ignored->{})).isInstanceOf(IllegalArgumentException.class);
            market=store.dbNow();
            var release2=store.dbNow();
            if(!release2.isAfter(market))release2=market.plusNanos(1000);
            var later=filing(selected,period,2,first,release2,input(Code.OPERATING_REVENUE,551),input(Code.NET_PROFIT,20));
            successor=store.submit(later,launch.plusSeconds(3600),ignored->{}).id();
            assertThat(store.statements(selected.issuer(),SOURCE,selected,new Cut(market,store.dbNow())).getFirst()
                    .fact(Code.OPERATING_REVENUE).normalized()).isEqualByComparingTo("501");
            var ledger=app.getBean(CalculationLedger.class);
            var sourceId=found.fact(Code.OPERATING_REVENUE).id().toString();
            var calcId=ledger.append(new CalculationLedger.Draft("fundamental",selected.issuer(),"fixture.v1",market,store.dbNow(),
                    List.of(sourceId),Map.of("revenue",501),null,launch.plusSeconds(3600)));
            ledger.witness("fundamental");
            assertThat(ledger.impacted("fundamental",sourceId,10)).extracting(CalculationLedger.Impact::id).containsExactly(calcId);
        }
        long restarting=System.nanoTime();
        try(var app=start(settings)) {
            var store=app.getBean(FinancialStore.class);
            assertThat(store.witness()).isOne();
            restartMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-restarting);
            var original=store.statements(selected.issuer(),SOURCE,selected,new Cut(market,market)).getFirst();
            var corrected=store.statements(selected.issuer(),SOURCE,selected,new Cut(market,store.dbNow())).getFirst();
            assertThat(original.fact(Code.OPERATING_REVENUE).normalized()).isEqualByComparingTo("501");
            assertThat(corrected.fact(Code.OPERATING_REVENUE).normalized()).isEqualByComparingTo("551");
            assertThat(corrected.fact(Code.OPERATING_REVENUE).filingId()).isEqualTo(successor);
            assertThat(corrected.fact(Code.OPERATING_REVENUE).predecessor()).isEqualTo(original.fact(Code.OPERATING_REVENUE).id());
            assertThat(corrected.fact(Code.NET_PROFIT)).isNull();
            assertThat(corrected.fact(Code.ASSETS).id()).isEqualTo(original.fact(Code.ASSETS).id());
            var jdbc=app.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+schema+".financial_filing",Integer.class)).isEqualTo(51);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+schema+".financial_fact",Integer.class)).isEqualTo(202);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+schema+".financial_import_audit",Integer.class)).isEqualTo(53);
            assertThat(store.reconcileCalculationObligations(SOURCE)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+schema+".calculation_work",Integer.class)).isZero();
            jdbc.update("INSERT INTO "+schema+".calculation_dispatch_grant (kind,until_at,cadence_seconds) VALUES ('FINANCIAL',?,1)",
                    CalculationLedger.sql(store.dbNow().plusSeconds(60)));
            assertThat(store.reconcileCalculationObligations(SOURCE)).isEqualTo(32);
            assertThat(store.reconcileCalculationObligations(SOURCE)).isEqualTo(19);
            assertThat(store.reconcileCalculationObligations(SOURCE)).isZero();
            var obligations=jdbc.query("SELECT source_id FROM "+schema+".calculation_work WHERE kind='FINANCIAL'",
                    (rs,i)->rs.getObject(1,UUID.class));
            var filings=jdbc.query("SELECT id FROM "+schema+".financial_filing WHERE source=?",
                    (rs,i)->rs.getObject(1,UUID.class),SOURCE);
            assertThat(obligations).hasSize(51).containsExactlyInAnyOrderElementsOf(filings);
            System.out.println("CLOSURE financial startup reconciliation matched 51 exact filing obligations across two pages");
            var bytes=jdbc.queryForObject("SELECT sum(pg_total_relation_size(oid)) FROM pg_class WHERE relnamespace=to_regnamespace(?) "
                    +"AND relname IN ('financial_filing','financial_fact','financial_import_audit')",Long.class,schema);
            var evidence=Map.of("test","FinancialPostgresIT","workers",4,"parallelPopulation",50,"importBatchMs",importMs,
                    "documentImportMs",FinancialCapacityTest.timed(List.copyOf(timings)),"restartToWitnessMs",restartMs,"relationTotalBytes",bytes,
                    "identityCounts",Map.of("filings",51,"factRevisions",202,"auditRows",53));
            java.nio.file.Files.write(java.nio.file.Path.of("target","snt05-postgres.json"),JSON.writeValueAsBytes(evidence));
        }
    }

    @Test void qualifiedExpectationUsesOriginalReleaseAndWithdrawnEvidenceRemainsUnavailable() {
        var url=System.getenv("SENTINEL_INTELLIGENCE_IT_URL");
        if(!ReferenceFormat.matches(url,"jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{4,5}/sentinel_intelligence")) {
            throw new IllegalStateException("Use an owned local intelligence fixture");
        }
        var schema="sentinel_f_"+UUID.randomUUID().toString().replace("-","");
        var settings=Map.<String,Object>of("spring.datasource.url",url,"spring.datasource.username",System.getenv("SENTINEL_INTELLIGENCE_IT_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_INTELLIGENCE_IT_PASSWORD"),"sentinel.storage.database","sentinel_intelligence",
                "sentinel.storage.schema",schema,"spring.main.banner-mode","off");
        var context=context(54,Sector.INDUSTRIAL);
        var fiscal=LocalDate.of(2024,4,1);
        var period=new Period(fiscal,fiscal,fiscal.plusMonths(3),1,PeriodKind.QUARTER);
        try(var app=start(settings)) {
            var store=app.getBean(FinancialStore.class);
            var expiry=store.dbNow().plusSeconds(3600);
            var estimate=new FinancialStore.ExpectationInput(context,period,input(Code.ORDINARY_PARENT_EARNINGS,100),
                    store.dbNow().minusSeconds(10));
            var expectation=store.submitExpectation(SOURCE,estimate,expiry);
            assertThat(store.submitExpectation(SOURCE,estimate,expiry)).isEqualTo(expectation);
            assertThat(store.witnessExpectations()).isOne();
            var initialRelease=store.dbNow();
            var actual=store.submit(filing(context,period,1,null,initialRelease,input(Code.ORDINARY_PARENT_EARNINGS,130)),
                    expiry,ignored->{}).id();
            assertThat(store.witness()).isOne();
            var cut=new Cut(store.dbNow(),store.dbNow());
            var visible=store.statements(context.issuer(),SOURCE,context,cut).getFirst().fact(Code.ORDINARY_PARENT_EARNINGS);
            var surprise=store.earningsSurprise(SOURCE,visible,context,cut);
            assertThat(surprise.firstFiling()).isEqualTo(actual);
            assertThat(surprise.value().expectation()).isEqualTo(expectation.toString());
            assertThat(surprise.value().difference()).isEqualByComparingTo("30");

            // Even an estimate carrying an earlier publication timestamp is late when its SQL witness follows release.
            var late=store.submitExpectation(SOURCE,new FinancialStore.ExpectationInput(context,period,
                    input(Code.ORDINARY_PARENT_EARNINGS,115),initialRelease.minusNanos(1000)),expiry);
            assertThat(late).isNotEqualTo(expectation);
            assertThat(store.witnessExpectations()).isOne();
            var restatement=store.submit(filing(context,period,2,actual,store.dbNow(),input(Code.ORDINARY_PARENT_EARNINGS,120)),
                    expiry,ignored->{}).id();
            assertThat(store.witness()).isOne();
            var later=new Cut(store.dbNow(),store.dbNow());
            var revised=store.statements(context.issuer(),SOURCE,context,later).getFirst().fact(Code.ORDINARY_PARENT_EARNINGS);
            assertThat(revised.filingId()).isEqualTo(restatement);
            var corrected=store.earningsSurprise(SOURCE,revised,context,later);
            assertThat(corrected.firstFiling()).isEqualTo(actual);
            assertThat(corrected.value().difference()).isEqualByComparingTo("20");
            assertThat(store.withdrawExpectation(SOURCE,expectation)).isTrue();
            assertThat(store.withdrawExpectation(SOURCE,expectation)).isFalse();
            assertThat(store.earningsSurprise(SOURCE,revised,context,later)).isNull();

            var ledger=app.getBean(CalculationLedger.class);
            UUID authority=UUID.randomUUID();
            var ids=new ArrayList<UUID>();
            for(int i=0;i<3;i++) {
                var valuationCut=store.dbNow().minusSeconds(20-i*4);
                var payload=Map.of("referenceEdition",authority.toString(),"result",
                        Map.of("actionEvidence",List.of(),"values",List.of(Map.of("definition",Map.of("key","pe"),"value",10+i*10))));
                ids.add(ledger.append(new CalculationLedger.Draft("fundamental",context.issuer(),"fixture.valuation",
                        valuationCut,store.dbNow(),List.of(),payload,null,expiry)));
            }
            assertThat(ledger.witness("fundamental")).isEqualTo(3);
            var decision=new Cut(store.dbNow(),store.dbNow());
            var history=store.priorMultiples(context.issuer(),"fixture.valuation",authority,List.of(),decision,8);
            assertThat(history).extracting(p->UUID.fromString(p.revision())).containsExactlyInAnyOrderElementsOf(ids);
            var point=new ValuationComparisons.Point(context.issuer(),"pe",authority.toString(),new java.math.BigDecimal("25"),
                    decision.market(),decision.knowledge(),expiry,"subject");
            var percentile=ValuationComparisons.percentile(point,history,decision.knowledge(),2);
            assertThat(percentile.value()).isCloseTo(new java.math.BigDecimal("0.6666666666666666666666666666666667"),
                    org.assertj.core.data.Offset.offset(new java.math.BigDecimal("1E-32")));
            app.getBean(JdbcTemplate.class).update("UPDATE "+schema+".calculation_revision SET invalidated_at=clock_timestamp() WHERE id=?",ids.get(1));
            var original=store.priorMultiples(context.issuer(),"fixture.valuation",authority,List.of(),decision,8);
            assertThat(original).extracting(p->UUID.fromString(p.revision())).containsExactlyInAnyOrderElementsOf(ids);
            var replacementCut=new Cut(decision.market(),store.dbNow());
            var permitted=store.priorMultiples(context.issuer(),"fixture.valuation",authority,List.of(),replacementCut,8);
            assertThat(permitted).extracting(p->UUID.fromString(p.revision())).containsExactlyInAnyOrder(ids.getFirst(),ids.getLast());
            assertThat(ValuationComparisons.percentile(point,permitted,replacementCut.knowledge(),2).value()).isEqualByComparingTo("0.5");
        }
    }

    private static byte[] filing(Context c,Period p,int version,UUID prior,Instant publish,Input... facts) {
        return JSON.writeValueAsBytes(new Filing(1,SOURCE,"fixture-release-"+version,version,prior,c,p,Audit.REVIEWED,publish,publish,null,List.of(facts)));
    }

    private static org.springframework.context.ConfigurableApplicationContext start(Map<String,Object> settings) {
        var boot=new SpringApplication(SentinelApplication.class);
        boot.setWebApplicationType(WebApplicationType.NONE);
        boot.addInitializers(c->c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture-owned",settings)));
        return boot.run();
    }
}
