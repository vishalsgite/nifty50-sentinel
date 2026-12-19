
package com.zerored.sentinel.market.store;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.intelligence.CalculationDispatch;
import com.zerored.sentinel.intelligence.CalculationLedger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CalculationClosureIT {
    @TempDir java.nio.file.Path files;
    private static final int PAGE=96;
    private static final String TECHNICAL="MINUTE/LIVE_SNAPSHOT_BAR/2020-01-01/test";
    private static final Map<String,String> CONTEXT=Map.of("scope","CONSOLIDATED","reportingEntity","group");

    @Test void traversesTechnicalPopulationAcrossDurableRepairPages() throws Exception {
        traversePopulation(true);
    }

    @Test void traversesFinancialPopulationAcrossDurableRepairPages() throws Exception {
        traversePopulation(false);
    }

    private void traversePopulation(boolean bars) throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            var subject=UUID.randomUUID();
            var first=ledger.databaseNow().truncatedTo(ChronoUnit.SECONDS).minusSeconds(86400*20L);
            if (bars) {
                seed(fixture,"technical",subject,TECHNICAL,first,2305,"{}");
            } else {
                seed(fixture,"fundamental",subject,"eligible",first,2401,
                        "{\"query\":{\"context\":{\"scope\":\"CONSOLIDATED\",\"reportingEntity\":\"group\"},\"end\":\"2026-03-31\"}}");
                seed(fixture,"fundamental",subject,"other-context",first,350,
                        "{\"query\":{\"context\":{\"scope\":\"STANDALONE\",\"reportingEntity\":\"group\"},\"end\":\"2026-03-31\"}}");
                seed(fixture,"fundamental",subject,"older",first,75,
                        "{\"query\":{\"context\":{\"scope\":\"CONSOLIDATED\",\"reportingEntity\":\"group\"},\"end\":\"2025-03-31\"}}");
            }
            var expected=originalCuts(fixture,subject,bars?TECHNICAL:"eligible");
            var work=bars?insertClaim(fixture,ledger,"LIVE",subject,"1",first)
                    :insertClaim(fixture,ledger,"FINANCIAL",subject,"filing",first);
            var family=bars?"technical":"fundamental";
            var seen=new HashSet<Instant>();
            Instant snapshot=null;
            int pages=0;
            while (true) {
                var sweep=ledger.beginRepair(work,family);
                if (snapshot==null) snapshot=sweep.before();
                assertThat(sweep.before()).isEqualTo(snapshot);
                assertThat(sweep.cursor()==null).isEqualTo(pages==0);
                List<CalculationDispatch.Cursor> page;
                if (bars) {
                    page=ledger.technicalRepairs(subject,"MINUTE","LIVE_SNAPSHOT_BAR","test",
                            LocalDate.of(2026,1,1),first,sweep,PAGE)
                            .stream().map(CalculationLedger.TechnicalRepair::cursor).toList();
                } else {
                    page=ledger.financialRepairs(subject,CONTEXT,LocalDate.of(2026,3,31),sweep,PAGE)
                            .stream().map(CalculationLedger.RepairTarget::cursor).toList();
                }
                for (var item:page) {
                    assertThat(seen.add(item.market())).isTrue();
                    // Simulate a crash after the first successor commit, before the page cursor is advanced.
                    if (pages==0&&item.equals(page.getFirst())) {
                        var before=work;
                        var draft=draft(family,subject,item,sweep.before(),work);
                        var committed=ledger.appendOperational(draft,work);
                        expire(fixture,work);
                        work=renew(fixture,work);
                        assertThatThrownBy(() -> ledger.appendOperational(draft,before)).isInstanceOf(IllegalStateException.class);
                        assertThat(ledger.appendOperational(draft,work)).isEqualTo(committed);
                    } else {
                        ledger.appendOperational(draft(family,subject,item,sweep.before(),work),work);
                    }
                }
                assertThat(ledger.witness(family)).isEqualTo(page.size());
                pages++;
                if (page.size()<PAGE) {
                    dispatch.finishRepairPage(work,page.size(),0);
                    break;
                }
                dispatch.continueAfter(work,page.getLast(),page.size(),0);
                work=renew(fixture,work);
            }
            assertThat(seen).isEqualTo(expected);
            var successorCuts=fixture.jdbc.query("SELECT market_cut FROM "+fixture.table("calculation_revision")
                    +" WHERE family=? AND subject=? AND predecessor IS NOT NULL",
                    (rs,i)->rs.getObject(1,OffsetDateTime.class).toInstant(),family,subject);
            assertThat(successorCuts).hasSize(seen.size()).containsExactlyInAnyOrderElementsOf(seen);
            System.out.printf("CLOSURE %s reconciled %d exact successor cuts over %d pages%n",family,seen.size(),pages);
        }
    }

    @Test void completedSourceRequeuedForWithdrawalHasFourNewOutcomes() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            long time=MarketQaSupport.now().minusSeconds(1000).getEpochSecond();
            var observed=fixture.input(fixture.normalizer(),com.zerored.sentinel.market.WireFixture.packet(
                    com.zerored.sentinel.market.WireFixture.token(0),time,time,12500,1,100,5,6,0));
            fixture.admit(observed);
            fixture.journal.pending(fixture.lease,16);
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            var calls=new java.util.concurrent.ConcurrentLinkedQueue<CalculationDispatch.Work>();
            dispatch.register(List.of("LIVE","PRICE"),MarketQaSupport.now().plusSeconds(60),
                    java.time.Duration.ofSeconds(5),()->{},calls::add);
            var source=observed.observation().id();
            String outcomes=fixture.table("calculation_work_outcome");
            String sql="SELECT count(*) FROM "+outcomes+" WHERE disposition='COMPLETED' AND source_id=?";
            PackagedIntelligenceFixture.await(()->fixture.jdbc.queryForObject(sql,Integer.class,source)==4,
                    java.time.Duration.ofSeconds(25),"four initial acknowledgements");
            var withdrawals=fixture.context.getBean(com.zerored.sentinel.intelligence.SourceWithdrawals.class);
            for (int i=0;i<2;i++) {
                assertThat(withdrawals.withdraw(com.zerored.sentinel.intelligence.SourceWithdrawals.Kind.MARKET,source)).isTrue();
                withdrawals.reconcile("LIVE");
                withdrawals.reconcile("PRICE");
            }
            PackagedIntelligenceFixture.await(()->fixture.jdbc.queryForObject(sql,Integer.class,source)==8,
                    java.time.Duration.ofSeconds(25),"four distinct withdrawal acknowledgements");
            assertThat(fixture.jdbc.queryForObject("SELECT count(DISTINCT (kind,variant)) FROM "+outcomes+
                    " WHERE source_id=? AND generation=2 AND disposition='COMPLETED'",Integer.class,source)).isEqualTo(4);
            assertThat(calls).hasSize(8);
        }
    }

    @Test void marketDispatchRecoversASourceWitnessedBeforeActivation() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var source=MarketQaSupport.now().minusSeconds(1000).getEpochSecond();
            var observed=fixture.input(fixture.normalizer(),com.zerored.sentinel.market.WireFixture.packet(
                    com.zerored.sentinel.market.WireFixture.token(0),source,source,12500,1,100,5,6,0));
            assertThat(fixture.admit(observed)).extracting(com.zerored.sentinel.market.MarketData.Result::disposition)
                    .containsExactly(com.zerored.sentinel.market.MarketData.Disposition.ACCEPTED);
            fixture.journal.pending(fixture.lease,16);
            var completed=new java.util.concurrent.ConcurrentLinkedQueue<CalculationDispatch.Work>();
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            dispatch.register(List.of("LIVE","PRICE"),MarketQaSupport.now().plusSeconds(60),
                    java.time.Duration.ofSeconds(5),()->{},completed::add);
            assertMarketObligations(completed,observed.observation(),4);

            // A restart can re-register its worker, but it cannot recreate a revoked grant.
            fixture.jdbc.update("DELETE FROM "+fixture.table("calculation_dispatch_grant")+" WHERE kind='LIVE'");
            dispatch.register(List.of("LIVE"),MarketQaSupport.now().plusSeconds(60),
                    java.time.Duration.ofSeconds(5),()->{},completed::add);
            assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM "+fixture.table("calculation_dispatch_grant")
                    +" WHERE kind='LIVE'",Integer.class)).isZero();

            var newSource=fixture.input(fixture.normalizer(),com.zerored.sentinel.market.WireFixture.packet(
                    com.zerored.sentinel.market.WireFixture.token(1),source,source,12700,1,100,5,6,0));
            assertThat(fixture.admit(newSource)).extracting(com.zerored.sentinel.market.MarketData.Result::disposition)
                    .containsExactly(com.zerored.sentinel.market.MarketData.Disposition.ACCEPTED);
            fixture.journal.pending(fixture.lease,16);
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('LIVE',clock_timestamp()+interval '1 minute',5)");
            assertMarketObligations(completed,newSource.observation(),8);
            long expires=System.nanoTime()+java.time.Duration.ofSeconds(4).toNanos();
            String outcomes=fixture.table("calculation_work_outcome");
            while(fixture.jdbc.queryForObject("SELECT count(*) FROM "+outcomes+" WHERE disposition='COMPLETED'",Integer.class)<8
                    &&System.nanoTime()<expires)Thread.sleep(25);
            assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM "+outcomes+" WHERE disposition='COMPLETED'",
                    Integer.class)).isEqualTo(8);
        }
    }

    private static void assertMarketObligations(java.util.Queue<CalculationDispatch.Work> observed,
                                                com.zerored.sentinel.market.MarketData.Observation source,
                                                int expectedTotal) throws InterruptedException {
        var deadline=System.nanoTime()+java.time.Duration.ofSeconds(5).toNanos();
        while(observed.size()<expectedTotal&&System.nanoTime()<deadline) Thread.sleep(25);
        assertThat(observed).hasSize(expectedTotal);
        var individual=observed.stream().filter(work->work.source().equals(source.id())).toList();
        assertThat(individual).extracting(CalculationDispatch.Work::kind).containsExactlyInAnyOrder("LIVE","LIVE","LIVE","PRICE");
        for(var work:individual) {
            if(work.kind().equals("LIVE")) {
                var exchange=source.quote().exchangeAt();
                var bucket=com.zerored.sentinel.market.CandleMath.bucket(source.session(),exchange,Integer.parseInt(work.variant()));
                assertThat(work.subject()).isEqualTo(source.instrument().listingId());
                assertThat(work.market()).isEqualTo(bucket.to());
            } else {
                var second=source.quote().exchangeAt().getEpochSecond();
                assertThat(work.subject()).isEqualTo(source.instrument().issuerId());
                assertThat(work.variant()).isEqualTo(source.instrument().listingId().toString());
                assertThat(work.market()).isEqualTo(Instant.ofEpochSecond((second/5+1)*5));
            }
        }
    }

    @Test void revokedDispatchCannotAppendOrWitnessAnUnpublishedResult() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var subject=UUID.randomUUID();
            var cut=ledger.databaseNow().minusSeconds(60);
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('LIVE',clock_timestamp()+interval '5 minutes',5)");
            var work=insertClaim(fixture,ledger,"LIVE",subject,"1",cut);
            var target=new CalculationDispatch.Cursor(cut,TECHNICAL);
            var id=ledger.appendOperational(draft("technical",subject,target,ledger.databaseNow(),work),work);
            fixture.jdbc.update("DELETE FROM "+fixture.table("calculation_dispatch_grant")+" WHERE kind='LIVE'");
            assertThat(ledger.witness("technical")).isZero();
            assertThat(fixture.jdbc.queryForObject("SELECT known_at IS NULL FROM "+fixture.table("calculation_revision")+" WHERE id=?",
                    Boolean.class,id)).isTrue();
            assertThatThrownBy(()->ledger.appendOperational(draft("technical",subject,target,ledger.databaseNow(),work),work))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void boundedWitnessCannotAcknowledgeAnotherUnpublishedRevision() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            var subject=UUID.randomUUID();
            var cut=ledger.databaseNow().minusSeconds(60);
            var work=insertClaim(fixture,ledger,"LIVE",subject,"1",cut);
            var target=new CalculationDispatch.Cursor(cut,TECHNICAL);
            var older=ledger.databaseNow();
            for (int i=0;i<256;i++) {
                ledger.append(new CalculationLedger.Draft("technical",subject,"independent/"+i,cut,
                        older,List.of("earlier"),Map.of("value",i),null,work.retainUntil()));
            }
            var input=ledger.beginRepair(work,"technical").before();
            var stranded=ledger.appendOperational(draft("technical",subject,target,input,work),work);
            assertThat(ledger.witness("technical")).isEqualTo(256);
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow())).isNull();

            // Completion can reject a pending result while preserving the resumable work.
            try {
                dispatch.finishRepairPage(work,0,0);
            } catch (IllegalStateException awaitingWitness) {
                assertThat(awaitingWitness.getClass().getSimpleName()).isEqualTo("PublicationPending");
            }
            fixture.jdbc.update("DELETE FROM "+fixture.table("calculation_dispatch_grant")+" WHERE kind='LIVE'");
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('LIVE',clock_timestamp()+interval '5 minutes',5)");
            assertThat(ledger.witness("technical")).isZero();
            assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM "+fixture.table("calculation_work")
                    +" WHERE subject=?",Long.class,subject)).as("replacement grant must have a durable obligation without a new source").isOne();
            expire(fixture,work);
            var replacement=renew(fixture,work);
            var fresh=ledger.beginRepair(replacement,"technical").before();
            var current=ledger.appendOperational(draft("technical",subject,target,fresh,replacement),replacement);
            assertThat(current).isNotEqualTo(stranded);
            assertThat(ledger.witness("technical")).isOne();
            dispatch.finishRepairPage(replacement,0,0);
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow()).id()).isEqualTo(current);
            assertThat(fixture.jdbc.queryForObject("SELECT publication_abandoned_at IS NOT NULL FROM "
                    +fixture.table("calculation_revision")+" WHERE id=?",Boolean.class,stranded)).isTrue();
        }
    }

    @Test void syntheticWithdrawalKeepsHistoricalViewAndDispatchesEvenAfterGrantAbsence() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var withdrawals=fixture.context.getBean(com.zerored.sentinel.intelligence.SourceWithdrawals.class);
            var sourceAt=MarketQaSupport.now().minusSeconds(1000).getEpochSecond();
            var observed=fixture.input(fixture.normalizer(),com.zerored.sentinel.market.WireFixture.packet(
                    com.zerored.sentinel.market.WireFixture.token(0),sourceAt,sourceAt,12500,1,100,5,6,0));
            assertThat(fixture.admit(observed)).extracting(com.zerored.sentinel.market.MarketData.Result::disposition)
                    .containsExactly(com.zerored.sentinel.market.MarketData.Disposition.ACCEPTED);
            fixture.journal.pending(fixture.lease,16);
            var source=observed.observation();
            var subject=source.instrument().issuerId();
            var market=ledger.databaseNow().minusSeconds(60);
            var id=ledger.append(new CalculationLedger.Draft("fundamental",subject,"old",market,ledger.databaseNow(),
                    List.of(source.id().toString()),Map.of("value",1),null,source.retainUntil()));
            ledger.witnessRevision("fundamental",id);
            var beforeWithdrawal=ledger.databaseNow();
            var pending=ledger.append(new CalculationLedger.Draft("fundamental",subject,"pending",market,ledger.databaseNow(),
                    List.of(source.id().toString()),Map.of("value",2),null,source.retainUntil()));
            var marketKind=com.zerored.sentinel.intelligence.SourceWithdrawals.Kind.MARKET;
            assertThat(withdrawals.withdraw(marketKind,source.id())).isTrue();
            assertThat(withdrawals.withdraw(marketKind,source.id())).isTrue();
            assertThat(withdrawals.reconcile("LIVE")).isZero();
            assertThat(ledger.witness("fundamental")).isZero();
            assertThat(ledger.read("fundamental",subject,"pending",market,ledger.databaseNow())).isNull();
            assertThat(fixture.jdbc.queryForObject("SELECT known_at IS NULL AND invalidated_at IS NOT NULL FROM "
                    +fixture.table("calculation_revision")+" WHERE id=?",Boolean.class,pending)).isTrue();
            assertThat(ledger.read("fundamental",subject,"old",market,beforeWithdrawal).id()).isEqualTo(id);
            assertThat(ledger.read("fundamental",subject,"old",market,ledger.databaseNow())).isNull();

            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('LIVE',clock_timestamp()+interval '5 minutes',1),"
                    +" ('PRICE',clock_timestamp()+interval '5 minutes',5)");
            assertThat(withdrawals.reconcile("LIVE")).isOne();
            assertThat(withdrawals.reconcile("PRICE")).isOne();
            assertThat(withdrawals.reconcile("LIVE")).isZero();
            assertThat(fixture.jdbc.query("SELECT kind FROM "+fixture.table("calculation_work")+" WHERE source_id=?",
                    (rs,i)->rs.getString(1),source.id())).containsExactlyInAnyOrder("LIVE","LIVE","LIVE","PRICE");
        }
    }

    @Test void delayedWithdrawalCommitCannotRewriteAnEarlierKnowledgeCut() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var source=UUID.randomUUID();
            var subject=UUID.randomUUID();
            var market=ledger.databaseNow().minusSeconds(60);
            var revision=ledger.append(new CalculationLedger.Draft("fundamental",subject,"delayed",market,
                    ledger.databaseNow(),List.of(source.toString()),Map.of("value",1),null,ledger.databaseNow().plusSeconds(600)));
            ledger.witnessRevision("fundamental",revision);

            var transactions=fixture.context.getBean(org.springframework.transaction.PlatformTransactionManager.class);
            var earlier=new org.springframework.transaction.support.TransactionTemplate(transactions).execute(ignored -> {
                fixture.jdbc.update("INSERT INTO "+fixture.table("analytical_source_withdrawal")
                        +" (source_kind,source_id,retain_until) VALUES ('MARKET',?,clock_timestamp()+interval '5 minutes')",source);
                return ledger.databaseNow();
            });

            var withdrawals=fixture.context.getBean(com.zerored.sentinel.intelligence.SourceWithdrawals.class);
            withdrawals.reconcile("PRICE");
            assertThat(ledger.read("fundamental",subject,"delayed",market,earlier)).isNotNull()
                    .extracting(CalculationLedger.Revision::id).isEqualTo(revision);
            assertThat(ledger.read("fundamental",subject,"delayed",market,ledger.databaseNow())).isNull();
        }
    }

    @Test void restoredGrantDoesNotPublishAnUnwitnessedResultFromTheRevokedGrant() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var subject=UUID.randomUUID();
            var cut=ledger.databaseNow().minusSeconds(60);
            var old=insertClaim(fixture,ledger,"LIVE",subject,"1",cut);
            var target=new CalculationDispatch.Cursor(cut,TECHNICAL);
            var prior=ledger.append(new CalculationLedger.Draft("technical",subject,TECHNICAL,cut,
                    ledger.databaseNow(),List.of("prior"),Map.of("value",0),null,old.retainUntil()));
            assertThat(ledger.witness("technical")).isOne();
            var frozen=ledger.beginRepair(old,"technical");
            var oldId=ledger.appendOperational(draft("technical",subject,target,frozen.before(),old),old);

            fixture.jdbc.update("DELETE FROM "+fixture.table("calculation_dispatch_grant")+" WHERE kind='LIVE'");
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('LIVE',clock_timestamp()+interval '5 minutes',5)");
            assertThat(ledger.witness("technical")).as("replacement grants cannot witness prior grant results").isZero();
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow()).id()).isEqualTo(prior);

            expire(fixture,old);
            var current=renew(fixture,old);
            var nextFreeze=ledger.beginRepair(current,"technical");
            assertThat(nextFreeze.before()).isAfter(frozen.before());
            var currentId=ledger.appendOperational(draft("technical",subject,target,nextFreeze.before(),current),current);
            assertThat(currentId).isNotEqualTo(oldId);
            assertThat(ledger.witness("technical")).isOne();
            var currentResult=ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow());
            assertThat(currentResult.id()).isEqualTo(currentId);
            assertThat(currentResult.predecessor()).isEqualTo(prior);
            assertThat(fixture.jdbc.queryForObject("SELECT publication_abandoned_at IS NOT NULL AND known_at IS NULL FROM "
                    +fixture.table("calculation_revision")+" WHERE id=?",Boolean.class,oldId)).isTrue();
        }
    }

    @Test void sourceAndFreshLanesProgressWhileAHistoryHandlerIsBlocked() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            var blocker=new java.util.concurrent.CountDownLatch(1);
            var entered=new java.util.concurrent.CountDownLatch(1);
            var live=new java.util.concurrent.CountDownLatch(1);
            var expires=MarketQaSupport.now().plusSeconds(90);
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('HISTORY',?,5)",sql(expires));
            var due=MarketQaSupport.now().minusSeconds(1200);
            fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_work")
                    +" (kind,subject,variant,market_cut,source_id,retain_until,available_at) VALUES ('HISTORY',?,'MINUTE',?,?,?,?)",
                    UUID.randomUUID(),sql(due),UUID.randomUUID(),sql(expires),sql(due));
            dispatch.register(List.of("LIVE","HISTORY"),expires,java.time.Duration.ofSeconds(5),()->{},work -> {
                if ("LIVE".equals(work.kind())) {
                    live.countDown();
                    return;
                }
                entered.countDown();
                try {
                    blocker.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Fixture worker interrupted",interrupted);
                }
            });
            try {
                assertThat(entered.await(6,java.util.concurrent.TimeUnit.SECONDS)).as("history must hold its handler").isTrue();
                var second=MarketQaSupport.now().minusSeconds(1000).getEpochSecond();
                var observed=fixture.input(fixture.normalizer(),com.zerored.sentinel.market.WireFixture.packet(
                        com.zerored.sentinel.market.WireFixture.token(0),second,second,12500,1,100,5,6,0));
                assertThat(fixture.admit(observed)).extracting(com.zerored.sentinel.market.MarketData.Result::disposition)
                        .containsExactly(com.zerored.sentinel.market.MarketData.Disposition.ACCEPTED);
                fixture.journal.pending(fixture.lease,16);
                assertThat(live.await(4,java.util.concurrent.TimeUnit.SECONDS))
                        .as("a live obligation must execute while the independently claimed history handler is blocked").isTrue();
                assertThat(fixture.jdbc.queryForObject("SELECT live_calculation_checked FROM "
                        +fixture.table("market_outbox")+" WHERE id=?",Boolean.class,observed.observation().id())).isTrue();
            } finally {
                blocker.countDown();
            }
        }
    }

    @Test void historicalWindowsRetainTheEarliestDirtyCutWhenTheirEndCoalesces() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var jdbc=fixture.jdbc;
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var listing=fixture.roster.authorized().values().iterator().next().listingId();
            var security=fixture.roster.authorized().values().iterator().next().securityId();
            var end=ledger.databaseNow().minusSeconds(60);
            var older=end.minusSeconds(86_400);
            var oldest=end.minusSeconds(172_800);
            UUID wide=UUID.randomUUID(),narrow=UUID.randomUUID(),lateRange=UUID.randomUUID();
            var now=ledger.databaseNow();
            jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                    +" (kind,until_at,cadence_seconds) VALUES ('HISTORY',?,5)",sql(now.plusSeconds(300)));
            historyWindow(fixture,wide,listing,security,older,end,now.minusSeconds(5));
            historyWindow(fixture,narrow,listing,security,end.minusSeconds(60),end,now.minusSeconds(4));

            // Exercise the same private assembly used by the production controller while
            // keeping the calculation worker suspended for deterministic checkpoint inspection.
            var type=Class.forName("com.zerored.sentinel.technical.TechnicalAssembly");
            var constructor=type.getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            var assembly=constructor.newInstance(jdbc,fixture.schema,null,null,null,null);
            var reconcile=type.getDeclaredMethod("reconcileHistoryObligations");
            reconcile.setAccessible(true);
            assertThat(reconcile.invoke(assembly)).isEqualTo(2);
            String work=fixture.table("calculation_work");
            assertThat(jdbc.queryForObject("SELECT source_id FROM "+work+" WHERE kind='HISTORY'",UUID.class)).isEqualTo(narrow);
            assertThat(jdbc.queryForObject("SELECT dirty_from FROM "+work+" WHERE kind='HISTORY'",OffsetDateTime.class).toInstant())
                    .isEqualTo(older);

            var running=claim(fixture,"HISTORY",listing);
            assertThat(running.source()).isEqualTo(narrow);
            assertThat(running.generation()).isOne();
            historyWindow(fixture,lateRange,listing,security,oldest,end,now.minusSeconds(10));
            assertThat(reconcile.invoke(assembly)).isEqualTo(1);
            assertThat(reconcile.invoke(assembly)).isEqualTo(0);
            assertThat(jdbc.queryForObject("SELECT source_id FROM "+work+" WHERE kind='HISTORY'",UUID.class)).isEqualTo(narrow);
            assertThat(jdbc.queryForObject("SELECT dirty_from FROM "+work+" WHERE kind='HISTORY'",OffsetDateTime.class).toInstant())
                    .isEqualTo(oldest);
            assertThat(jdbc.queryForObject("SELECT generation FROM "+work+" WHERE kind='HISTORY'",Integer.class)).isEqualTo(2);
            assertThat(jdbc.query("SELECT disposition FROM "+fixture.table("calculation_work_outcome")
                    +" WHERE kind='HISTORY' AND subject=? AND source_id=? AND generation=1",(rs,n)->rs.getString(1),listing,narrow))
                    .containsExactly("SUPERSEDED");

            String basis="HISTORICAL_PROXY", policy="fixture";
            for(var target:List.of(oldest,older,end)) {
                var day=LocalDate.ofInstant(target.minusNanos(1000),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
                seed(fixture,"technical",listing,"SESSION_RV_RATIO/"+basis+"/"+day+"/"+policy,target,1,"{}");
            }
            var firstDate=LocalDate.ofInstant(oldest.minusNanos(1000),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
            var endDate=LocalDate.ofInstant(end.minusNanos(1000),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
            var targets=ledger.technicalRepairs(listing,"MINUTE",basis,policy,firstDate,endDate,oldest,true,
                    new CalculationDispatch.Repair(ledger.databaseNow(),null),5);
            assertThat(targets).extracting(row->row.cursor().market()).containsExactly(oldest,older,end);
        }
    }

    private static void historyWindow(MarketQaSupport fixture,UUID id,UUID listing,UUID security,
                                      Instant first,Instant end,Instant witnessed) {
        fixture.jdbc.update("INSERT INTO "+fixture.table("history_window")+" (id,intent,source_key,plan_key,priority,state)"
                +" VALUES (?,'{}',?,?,0,'DONE')",id,id,id);
        fixture.jdbc.update("INSERT INTO "+fixture.table("history_result")
                +" (window_id,disposition,coverage,acquired_at,witnessed_at,retain_until) VALUES (?,'COMPLETE','{}',?,?,?)",
                id,sql(witnessed),sql(witnessed),sql(witnessed.plusSeconds(600)));
        for(var cut:List.of(first,end)) {
            fixture.jdbc.update("INSERT INTO "+fixture.table("history_revision")
                    +" (id,result_id,reference_edition,calendar_sha256,security_id,listing_id,provider,basis,candle_interval,"
                    +"trade_date,bucket_from,bucket_to) VALUES (?,?,?,?,?,?,'kite-fixture','UNADJUSTED','MINUTE',?,?,?)",
                    UUID.randomUUID(),id,fixture.roster.edition(),"0".repeat(64),security,listing,
                    LocalDate.ofInstant(cut.minusNanos(1000),com.zerored.sentinel.history.History.EXCHANGE_ZONE),
                    sql(cut.minusSeconds(60)),sql(cut));
        }
    }

    @Test void leaseAndSourceGenerationFencePublicationAndReaderWithholdsPendingOutcome() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var subject=UUID.randomUUID();
            var cut=ledger.databaseNow().minusSeconds(60);
            var input=ledger.databaseNow();
            var original=ledger.append(new CalculationLedger.Draft("technical",subject,TECHNICAL,cut,
                    input,List.of(),Map.of("value",0),null,input.plusSeconds(180)));
            assertThat(ledger.witness("technical")).isOne();
            var old=insertClaim(fixture,ledger,"LIVE",subject,"1",cut);
            var later=ledger.databaseNow();
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,later)).isNull();
            var target=new CalculationDispatch.Cursor(cut,TECHNICAL);
            expire(fixture,old);
            assertThatThrownBy(() -> ledger.appendOperational(draft("technical",subject,target,later,old),old))
                    .isInstanceOf(IllegalStateException.class);
            var acquired=renew(fixture,old);
            fixture.jdbc.update("UPDATE "+fixture.table("calculation_work")
                    +" SET generation=generation+1,source_id=gen_random_uuid(),fence=NULL,lease_until=NULL WHERE subject=?",subject);
            assertThatThrownBy(() -> ledger.appendOperational(draft("technical",subject,target,later,acquired),acquired))
                    .isInstanceOf(IllegalStateException.class);
            var current=renew(fixture,acquired);
            var fresh=ledger.databaseNow();
            var successor=ledger.appendOperational(draft("technical",subject,target,fresh,current),current);
            assertThat(ledger.witness("technical")).isOne();
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow()).id()).isEqualTo(successor);
            assertThat(fixture.jdbc.queryForObject("SELECT predecessor FROM "+fixture.table("calculation_revision")+" WHERE id=?",
                    UUID.class,successor)).isEqualTo(original);
            var changed=ledger.databaseNow();
            var revised=ledger.appendOperational(new CalculationLedger.Draft("technical",subject,TECHNICAL,cut,changed,
                    List.of(current.source().toString()),Map.of("value",2),null,current.retainUntil()),current);
            assertThat(revised).isNotEqualTo(successor);
            assertThat(ledger.witness("technical")).isOne();
            var earlier=ledger.databaseNow();
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,earlier).id()).isEqualTo(revised);
            ledger.invalidate("technical",subject,target,ledger.databaseNow(),current);
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow())).isNull();
            assertThat(ledger.read("technical",subject,TECHNICAL,cut,earlier).id()).isEqualTo(revised);
            assertThatThrownBy(() -> ledger.impacted("technical","live/MINUTE/2026-01-01T00:00:00Z/1",10))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void ledgerCommitRecoversFromActualDeadlockAndConnectionTermination() throws Exception {
        try (var fixture=new MarketQaSupport(files); var workers=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var pool=fixture.context.getBean(javax.sql.DataSource.class);
            for (boolean terminate:List.of(false,true)) {
                var subject=UUID.randomUUID();
                var cut=ledger.databaseNow().minusSeconds(60);
                var current=insertClaim(fixture,ledger,"LIVE",subject,"1",cut);
                var pending=draft("technical",subject,new CalculationDispatch.Cursor(cut,TECHNICAL),ledger.databaseNow(),current);
                var series=fixture.schema+".technical/"+subject+"/"+TECHNICAL+"/"+cut;
                try (var blocker=pool.getConnection()) {
                    blocker.setAutoCommit(false);
                    try (var lock=blocker.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")) {
                        lock.setString(1,series);
                        lock.execute();
                    }
                    var writer=workers.submit(() -> ledger.appendOperational(pending,current));
                    Integer waiting=null;
                    long until=System.nanoTime()+java.time.Duration.ofSeconds(5).toNanos();
                    while(waiting==null&&System.nanoTime()<until) {
                        waiting=fixture.jdbc.query("SELECT pid FROM pg_locks WHERE locktype='advisory' AND NOT granted",
                                (rs,i)->rs.getInt(1)).stream().findFirst().orElse(null);
                        if(waiting==null)Thread.sleep(10);
                    }
                    assertThat(waiting).as("blocked calculation transaction").isNotNull();
                    String blockerState=null;
                    if(terminate) {
                        assertThat(fixture.jdbc.queryForObject("SELECT pg_terminate_backend(?)",Boolean.class,waiting)).isTrue();
                    } else {
                        try (var conflict=blocker.prepareStatement("SELECT 1 FROM "+fixture.table("calculation_work")+" WHERE subject=? FOR UPDATE")) {
                            conflict.setQueryTimeout(5);
                            conflict.setObject(1,subject);
                            conflict.execute();
                        } catch(java.sql.SQLException failure) {
                            blockerState=failure.getSQLState();
                        }
                    }
                    blocker.rollback();
                    String writerState=null;
                    try {
                        writer.get(10,java.util.concurrent.TimeUnit.SECONDS);
                    } catch(java.util.concurrent.ExecutionException failure) {
                        writerState=sqlState(failure);
                    }
                    if(terminate) assertThat(writerState).isIn("57P01","08006");
                    else assertThat(java.util.Arrays.asList(blockerState,writerState)).contains("40P01");
                }
                var recovered=ledger.appendOperational(pending,current);
                assertThat(ledger.witness("technical")).isOne();
                assertThat(ledger.read("technical",subject,TECHNICAL,cut,ledger.databaseNow()).id()).isEqualTo(recovered);
                assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM "+fixture.table("calculation_revision")+" WHERE subject=?",
                        Integer.class,subject)).isOne();
            }
            System.out.println("CLOSURE actual calculation transaction deadlock and disconnect reconciled one result each");
        }
    }

    private static String sqlState(Throwable failure) {
        for (Throwable cause=failure;cause!=null;cause=cause.getCause()) {
            if (cause instanceof org.springframework.transaction.TransactionSystemException transaction
                    && transaction.getApplicationException()!=null) {
                var original=sqlState(transaction.getApplicationException());
                if(original!=null)return original;
            }
            if(cause instanceof java.sql.SQLException sql&&sql.getSQLState()!=null)return sql.getSQLState();
        }
        return null;
    }

    private static CalculationLedger.Draft draft(String family,UUID subject,CalculationDispatch.Cursor target,
                                                  Instant known,CalculationDispatch.Work work) {
        return new CalculationLedger.Draft(family,subject,target.variant(),target.market(),known,
                List.of(work.source().toString()),Map.of("value",1),null,work.retainUntil());
    }

    private static CalculationDispatch.Work insertClaim(MarketQaSupport fixture,CalculationLedger ledger,String kind,
                                                         UUID subject,String variant,Instant cut) {
        fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_dispatch_grant")
                +" (kind,until_at,cadence_seconds) VALUES (?,clock_timestamp()+interval '5 minutes',5) ON CONFLICT DO NOTHING",kind);
        fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_work")
                +" (kind,subject,variant,market_cut,source_id,retain_until,available_at) VALUES (?,?,?,?,?,?,?)",
                kind,subject,variant,sql(cut),UUID.randomUUID(),sql(ledger.databaseNow().plusSeconds(300)),sql(cut));
        return claim(fixture,kind,subject);
    }

    private static void expire(MarketQaSupport fixture,CalculationDispatch.Work work) {
        fixture.jdbc.update("UPDATE "+fixture.table("calculation_work")
                +" SET lease_until=clock_timestamp() WHERE kind=? AND subject=? AND fence IS NOT NULL",work.kind(),work.subject());
    }

    private static CalculationDispatch.Work renew(MarketQaSupport fixture,CalculationDispatch.Work work) {
        return claim(fixture,work.kind(),work.subject());
    }

    private static CalculationDispatch.Work claim(MarketQaSupport fixture,String kind,UUID subject) {
        return fixture.jdbc.query("UPDATE "+fixture.table("calculation_work")+" w"
                +" SET fence=gen_random_uuid(),lease_until=clock_timestamp()+interval '60 seconds',"
                +" lease_grant_id=(SELECT grant_id FROM "+fixture.table("calculation_dispatch_grant")+" g WHERE g.kind=w.kind)"
                +" WHERE kind=? AND subject=? AND (fence IS NULL OR lease_until<=clock_timestamp()) RETURNING *",
                (rs,i)->{
                    var known=rs.getObject("repair_before",OffsetDateTime.class);
                    var cursor=rs.getObject("repair_market",OffsetDateTime.class);
                    var repair=known==null?null:new CalculationDispatch.Repair(known.toInstant(),
                            cursor==null?null:new CalculationDispatch.Cursor(cursor.toInstant(),rs.getString("repair_variant")));
                    return new CalculationDispatch.Work(rs.getString("kind"),subject,rs.getString("variant"),
                            rs.getObject("market_cut",OffsetDateTime.class).toInstant(),rs.getObject("source_id",UUID.class),
                            rs.getObject("retain_until",OffsetDateTime.class).toInstant(),rs.getLong("generation"),
                            rs.getObject("fence",UUID.class),repair,null);
                },kind,subject).getFirst();
    }

    private static HashSet<Instant> originalCuts(MarketQaSupport fixture,UUID subject,String variant) {
        return new HashSet<>(fixture.jdbc.query("SELECT market_cut FROM "+fixture.table("calculation_revision")
                +" WHERE subject=? AND variant=?",(rs,i)->rs.getObject(1,OffsetDateTime.class).toInstant(),subject,variant));
    }

    private static void seed(MarketQaSupport fixture,String family,UUID subject,String variant,Instant first,int count,String payload) {
        fixture.jdbc.update("""
            INSERT INTO %s(id,series_key,family,subject,variant,market_cut,input_cut,input_ids,
                input_sha256,payload,payload_sha256,known_at,retain_until)
            SELECT gen_random_uuid(),concat(?, '/', ?::text, '/', ?, '/', to_char(cut AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"')),
                ?,?,?,cut,cut,'[]',repeat('0',64),?::jsonb,repeat('0',64),statement_timestamp()-interval '1 second',
                statement_timestamp()+interval '1 day'
            FROM (SELECT ?::timestamptz+n*interval '5 minutes' AS cut FROM generate_series(0,?-1) n) iterations
            """.formatted(fixture.table("calculation_revision")),family,subject,variant,family,subject,variant,payload,sql(first),count);
    }
}
