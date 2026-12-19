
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

    @Test void traversesMultiSessionPopulationsWithDurableCheckpointsAndExactSuccessors() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var ledger=fixture.context.getBean(CalculationLedger.class);
            var dispatch=fixture.context.getBean(CalculationDispatch.class);
            var subject=UUID.randomUUID();
            var first=ledger.databaseNow().truncatedTo(ChronoUnit.SECONDS).minusSeconds(86400*20L);
            seed(fixture,"technical",subject,TECHNICAL,first,2305,"{}");
            seed(fixture,"fundamental",subject,"eligible",first,2401,
                    "{\"query\":{\"context\":{\"scope\":\"CONSOLIDATED\",\"reportingEntity\":\"group\"},\"end\":\"2026-03-31\"}}");
            seed(fixture,"fundamental",subject,"other-context",first,350,
                    "{\"query\":{\"context\":{\"scope\":\"STANDALONE\",\"reportingEntity\":\"group\"},\"end\":\"2026-03-31\"}}");
            seed(fixture,"fundamental",subject,"older",first,75,
                    "{\"query\":{\"context\":{\"scope\":\"CONSOLIDATED\",\"reportingEntity\":\"group\"},\"end\":\"2025-03-31\"}}");
            var technical=insertClaim(fixture,ledger,"LIVE",subject,"1",first);
            var financial=insertClaim(fixture,ledger,"FINANCIAL",subject,"filing",first);
            var expectedTechnical=originalCuts(fixture,subject,TECHNICAL);
            var expectedFinancial=originalCuts(fixture,subject,"eligible");

            for (boolean bars:List.of(true,false)) {
                var work=bars?technical:financial;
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
                    pages++;
                    if (page.size()<PAGE) break;
                    dispatch.continueAfter(work,page.getLast(),page.size(),0);
                    work=renew(fixture,work);
                }
                assertThat(seen).isEqualTo(bars?expectedTechnical:expectedFinancial);
                var successorCuts=fixture.jdbc.query("SELECT market_cut FROM "+fixture.table("calculation_revision")
                        +" WHERE family=? AND subject=? AND predecessor IS NOT NULL",
                        (rs,i)->rs.getObject(1,OffsetDateTime.class).toInstant(),family,subject);
                assertThat(successorCuts).hasSize(seen.size()).containsExactlyInAnyOrderElementsOf(seen);
                System.out.printf("CLOSURE %s reconciled %d exact successor cuts over %d pages%n",family,seen.size(),pages);
            }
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
        fixture.jdbc.update("INSERT INTO "+fixture.table("calculation_work")
                +" (kind,subject,variant,market_cut,source_id,retain_until,available_at) VALUES (?,?,?,?,?,?,?)",
                kind,subject,variant,sql(cut),UUID.randomUUID(),sql(ledger.databaseNow().plusSeconds(300)),sql(cut));
        return claim(fixture,kind,subject);
    }

    private static void expire(MarketQaSupport fixture,CalculationDispatch.Work work) {
        fixture.jdbc.update("UPDATE "+fixture.table("calculation_work")
                +" SET lease_until=clock_timestamp() WHERE kind=? AND subject=?",work.kind(),work.subject());
    }

    private static CalculationDispatch.Work renew(MarketQaSupport fixture,CalculationDispatch.Work work) {
        return claim(fixture,work.kind(),work.subject());
    }

    private static CalculationDispatch.Work claim(MarketQaSupport fixture,String kind,UUID subject) {
        return fixture.jdbc.query("UPDATE "+fixture.table("calculation_work")
                +" SET fence=gen_random_uuid(),lease_until=clock_timestamp()+interval '60 seconds'"
                +" WHERE kind=? AND subject=? AND (fence IS NULL OR lease_until<=clock_timestamp()) RETURNING *",
                (rs,i)->{
                    var known=rs.getObject("repair_before",OffsetDateTime.class);
                    var cursor=rs.getObject("repair_market",OffsetDateTime.class);
                    var repair=known==null?null:new CalculationDispatch.Repair(known.toInstant(),
                            cursor==null?null:new CalculationDispatch.Cursor(cursor.toInstant(),rs.getString("repair_variant")));
                    return new CalculationDispatch.Work(rs.getString("kind"),subject,rs.getString("variant"),
                            rs.getObject("market_cut",OffsetDateTime.class).toInstant(),rs.getObject("source_id",UUID.class),
                            rs.getObject("retain_until",OffsetDateTime.class).toInstant(),rs.getLong("generation"),
                            rs.getObject("fence",UUID.class),repair);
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
