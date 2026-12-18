package com.zerored.sentinel.market.store;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.zerored.sentinel.market.CandleMath;
import com.zerored.sentinel.market.MarketIntake;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static com.zerored.sentinel.market.store.MarketQaSupport.*;
import static org.assertj.core.api.Assertions.*;

class MarketPostgresIT {
    @TempDir Path files;

    @Test
    void validatesOwnedMigrationsAndTimescalePartitioningWhenProvisioned() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            assertThat(rig.jdbc.queryForObject("SELECT count(*) FROM " + rig.table("flyway_schema_history")
                    + " WHERE version IN ('1','2','3','4') AND success",Integer.class)).isEqualTo(4);
            assertThat(rig.jdbc.queryForObject("SHOW synchronous_commit",String.class)).isEqualTo("on");
            assertThat(rig.jdbc.queryForObject("SHOW fsync",String.class)).isEqualTo("on");
            int extension = rig.jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='timescaledb'",Integer.class);
            if (extension == 1) {
                int attached = rig.jdbc.queryForObject("SELECT count(*) FROM timescaledb_information.hypertables "
                        + "WHERE hypertable_schema=? AND hypertable_name='market_observation'",Integer.class,rig.schema);
                assertThat(attached).isOne();
            }
        }
    }

    @Test
    void atomicSqlJournalingSameSecondUniquenessAndExactCrossSystemIds() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            var parser = rig.normalizer();
            long at = now().getEpochSecond();
            byte[] a = packet(token(0),at,at,12500,5,650,10,20,0);
            byte[] b = packet(token(0),at,at,12500,6,650,10,20,0);
            byte[] c = packet(token(0),at,at,12500,6,651,10,21,1);
            var a1 = rig.input(parser,a);
            var dup = rig.input(parser,a);
            var b1 = rig.input(parser,b);
            var a2 = rig.input(parser,a);
            var c1 = rig.input(parser,c);
            var rejected = rig.input(parser,packet(token(200),at,at,12500,5,650,10,20,0));
            var results = rig.admit(a1,dup,b1,a2,c1,rejected);
            assertThat(results).extracting(Result::disposition).containsExactly(Disposition.ACCEPTED,Disposition.DUPLICATE,
                    Disposition.ACCEPTED,Disposition.ACCEPTED,Disposition.ACCEPTED,Disposition.REJECTED);
            assertThat(rig.admit(a1,dup,b1,a2,c1,rejected)).isEqualTo(results);
            assertThat(rig.journal.backlog(Scope.SYNTHETIC)).isEqualTo(new MarketJournal.Backlog(4,0,0));
            String topic = newTopic("exact");
            try (var sink = sink(topic,topic)) {
                var pub = new MarketOutbox(rig.journal,rig.lease,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                assertThat(pub.publishOnce()).isEqualTo(new MarketOutbox.Outcome(MarketOutbox.Status.CONFIRMED,4));
            }
            var oracle = List.of(a1.id(),b1.id(),a2.id(),c1.id());
            assertThat(observed(topic,4)).containsExactlyElementsOf(oracle);
            assertThat(dbIds(rig)).containsExactlyInAnyOrderElementsOf(oracle);
            assertThat(rig.journal.backlog(Scope.SYNTHETIC)).isEqualTo(new MarketJournal.Backlog(0,4,0));
        }
    }

    @Test
    void hardProcessStopAfterKafkaCommitRetainsReplayObligation() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            var row = rig.input(rig.normalizer(),simple(3,11));
            assertThat(rig.admit(row).getFirst().disposition()).isEqualTo(Disposition.ACCEPTED);
            String topic = newTopic("hardstop");
            String classpath = System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
            String java = Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
            Process child = new ProcessBuilder(java,"-Duser.timezone=UTC","-cp",classpath,MarketRecoveryChild.class.getName(),
                    rig.schema,files.toString(),rig.lease.owner().toString(),Long.toString(rig.lease.processEpoch()),topic,topic)
                    .redirectErrorStream(true).redirectOutput(files.resolve("owned-child.log").toFile()).start();
            try {
                assertThat(child.waitFor(45,TimeUnit.SECONDS)).isTrue();
                assertThat(child.exitValue()).isEqualTo(73);
            } finally { if (child.isAlive()) child.destroyForcibly(); }
            assertThat(dbIds(rig)).containsExactly(row.id());
            assertThat(observed(topic,1)).containsExactly(row.id());
            assertThat(rig.journal.backlog(Scope.SYNTHETIC).waiting()).isOne();

            try (var sink = sink(topic,topic)) {
                var outbox = new MarketOutbox(rig.journal,rig.lease,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                assertThat(outbox.publishOnce().acknowledged()).isOne();
            }
            assertThat(observed(topic,2)).containsExactly(row.id(),row.id());
            assertThat(dbIds(rig)).containsExactly(row.id());
            assertThat(rig.journal.backlog(Scope.SYNTHETIC).acknowledged()).isOne();
        }
    }

    @Test
    void wholeGatewayHardStopLeavesDurableInputAndRequiresExactFencedReplacement() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            String classpath = System.getProperty("surefire.test.class.path",System.getProperty("java.class.path"));
            String java = Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
            Process gateway = new ProcessBuilder(java,"-Duser.timezone=UTC","-cp",classpath,MarketRecoveryChild.class.getName(),
                    rig.schema,files.toString(),rig.lease.owner().toString(),Long.toString(rig.lease.processEpoch()),
                    "gateway",rig.stream.sessionId().toString()).redirectErrorStream(true)
                    .redirectOutput(files.resolve("owned-gateway-child.log").toFile()).start();
            try {
                assertThat(gateway.waitFor(45,TimeUnit.SECONDS)).isTrue();
                assertThat(gateway.exitValue()).isEqualTo(75);
            } finally { if (gateway.isAlive()) gateway.destroyForcibly(); }
            var identity = dbIds(rig);
            assertThat(identity).hasSize(1);
            assertThat(rig.jdbc.queryForObject("SELECT (body #>> '{quote,lastPricePaise}')::integer FROM "
                    + rig.table("market_observation"),Integer.class)).isEqualTo(12_879);
            assertThat(rig.journal.backlog(Scope.SYNTHETIC).waiting()).isOne();
            assertThat(rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID())).isNull();
            assertThat(rig.journal.fence(rig.lease)).isTrue();
            var replacement = rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID());
            String topic = newTopic("gateway-restart");
            try (var sink = sink(topic,topic)) {
                var recovered = new MarketOutbox(rig.journal,replacement,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                assertThat(recovered.publishOnce().acknowledged()).isOne();
            }
            assertThat(observed(topic,1)).containsExactlyElementsOf(identity);
        }
    }

    @Test
    void failedSqlWriteRollsBackReceiptTailAndOutbox() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            var row = rig.input(rig.normalizer(),simple(0,11));
            rig.jdbc.execute("ALTER TABLE " + rig.table("market_outbox")
                    + " ADD CONSTRAINT fixture_no_write CHECK (false) NOT VALID");
            assertThatThrownBy(() -> rig.admit(row)).isInstanceOf(DataAccessException.class);
            assertThat(dbIds(rig)).isEmpty();
            assertThat(rig.journal.backlog(Scope.SYNTHETIC).waiting()).isZero();
            assertThat(rig.jdbc.queryForObject("SELECT count(*) FROM " + rig.table("market_tail"),Integer.class)).isZero();
            rig.jdbc.execute("ALTER TABLE " + rig.table("market_outbox") + " DROP CONSTRAINT fixture_no_write");
            assertThat(rig.admit(row).getFirst().observationId()).isEqualTo(row.id());
            assertThat(dbIds(rig)).containsExactly(row.id());
        }
    }

    @Test
    void realPostgresDeadlockRollsBackAndSameIdentityCanBeRetried() throws Exception {
        try (var rig = new MarketQaSupport(files);
             Connection other = rig.context.getBean(DataSource.class).getConnection();
             var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            long token = 70517;
            String trigger = rig.table("fixture_lock");
            rig.jdbc.execute("CREATE FUNCTION " + trigger + "() RETURNS trigger LANGUAGE plpgsql AS "
                    + "'BEGIN PERFORM pg_advisory_xact_lock(70517); RETURN NEW; END;'");
            rig.jdbc.execute("CREATE TRIGGER fixture_lock BEFORE INSERT ON " + rig.table("market_observation")
                    + " FOR EACH ROW EXECUTE FUNCTION " + trigger + "()");
            other.setAutoCommit(false);
            try (var sql = other.createStatement()) {
                sql.execute("SET LOCAL deadlock_timeout='3s'");
                sql.execute("SELECT pg_advisory_xact_lock(" + token + ")");
                var row = rig.input(rig.normalizer(),simple(3,11));
                var pending = threads.submit(() -> catchThrowable(() -> rig.admit(row)));
                long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
                Integer locks;
                do {
                    locks = rig.jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND NOT granted",Integer.class);
                    if (locks == 0) Thread.sleep(10);
                } while (locks == 0 && System.nanoTime()<deadline);
                if (locks == 0) other.rollback();
                assertThat(locks).isPositive();
                sql.execute("SELECT scope FROM " + rig.table("market_owner") + " FOR UPDATE");
                other.commit();
                Throwable problem = pending.get(6,TimeUnit.SECONDS);
                assertThat(problem).isNotNull();
                assertThat(MarketIntake.retryable(problem)).isTrue();
                assertThat(sqlState(problem)).isEqualTo("40P01");
                assertThat(rig.admit(row).getFirst().observationId()).isEqualTo(row.id());
                assertThat(dbIds(rig)).containsExactly(row.id());
            } finally { other.rollback(); }
        }
    }

    @Test
    void anUnavailableKafkaEndpointLeavesRecoverableBacklog() throws Exception {
        try (var rig = new MarketQaSupport(files); var listener = new ServerSocket()) {
            var row = rig.input(rig.normalizer(),simple(1,11));
            rig.admit(row);
            listener.bind(new InetSocketAddress("127.0.0.1",0));
            String unavailable = "127.0.0.1:" + listener.getLocalPort();
            String topic = newTopic("outage");
            try (var sink = sinkTo(topic,topic,unavailable,Duration.ofMillis(1600))) {
                var out = new MarketOutbox(rig.journal,rig.lease,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                assertThat(out.publishOnce().status()).isEqualTo(MarketOutbox.Status.RETRY);
            }
            assertThat(rig.journal.backlog(Scope.SYNTHETIC).waiting()).isOne();
            try (var sink = sink(topic,topic)) {
                var out = new MarketOutbox(rig.journal,rig.lease,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                assertThat(out.publishOnce().acknowledged()).isOne();
            }
            assertThat(observed(topic,1)).containsExactly(row.id());
        }
    }

    @Test
    void failedGatewayCannotWriteAfterExactOwnerFenceAndReplacement() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            var old = rig.input(rig.normalizer(),simple(3,11));
            assertThat(rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID())).isNull();
            assertThat(rig.journal.fence(new Lease(Scope.SYNTHETIC,UUID.randomUUID(),rig.lease.processEpoch()))).isFalse();
            assertThat(rig.journal.fence(rig.lease)).isTrue();
            var replacement = rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID());
            assertThat(replacement.processEpoch()).isEqualTo(rig.lease.processEpoch()+1);
            assertThat(rig.admit(old).getFirst().reason()).isEqualTo(Reason.FENCED);
            assertThat(dbIds(rig)).isEmpty();
            assertThat(rig.journal.open(replacement, 1, 5, rig.stream.sessionId(), now().plusSeconds(50))).isNull();
            assertThat(rig.journal.open(replacement, 1, 6, rig.stream.sessionId(), now().plusSeconds(50))).isNotNull();
        }
    }

    @Test
    void lateMarketEvidenceRevisesBaseAndBothRollupsAtAnIndependentCut() throws Exception {
        try (var rig = new MarketQaSupport(files)) {
            var parser = rig.normalizer();
            Instant base = now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusSeconds(60);
            long sec = base.getEpochSecond();
            var later = rig.input(parser,packet(token(0),sec+35,sec+35,12_530,8,180,10,15,0));
            var earlier = rig.input(parser,packet(token(0),sec+10,sec+10,12_500,7,130,10,15,0));
            assertThat(rig.admit(later,earlier)).extracting(Result::disposition)
                    .containsExactly(Disposition.ACCEPTED,Disposition.ACCEPTED);
            rig.journal.pending(rig.lease,16);
            var first = rig.bars.rebuild(later.observation(),Set.of(1,5,15),now(),200);
            assertThat(first).hasSize(3).allSatisfy(r -> {
                assertThat(r.candle().openPaise()).isEqualTo(12_500);
                assertThat(r.candle().closePaise()).isEqualTo(12_530);
                assertThat(r.candle().withinWindowCounterIncrease()).isEqualTo(50);
                assertThat(r.candle().exactVolume()).isNull();
            });
            var late = rig.input(parser,packet(token(0),sec+3,sec+3,12_470,5,120,10,15,0));
            rig.admit(late);
            rig.journal.pending(rig.lease,16);
            var revised = rig.bars.rebuild(late.observation(),Set.of(1,5,15),now(),200);
            assertThat(revised).hasSize(3).allSatisfy(r -> {
                assertThat(r.number()).isEqualTo(2);
                assertThat(r.predecessor()).isEqualTo(1);
                assertThat(r.candle().openPaise()).isEqualTo(12_470);
                assertThat(r.candle().lowPaise()).isEqualTo(12_470);
                assertThat(r.candle().closePaise()).isEqualTo(12_530);
                assertThat(r.candle().withinWindowCounterIncrease()).isEqualTo(60);
            });
            var bucket = CandleMath.bucket(late.observation().session(),base,1);
            assertThat(rig.bars.history(Scope.SYNTHETIC,late.observation().instrument().securityId(),bucket,3))
                    .extracting(CandleRevisions.Revision::number).containsExactly(2L,1L);
        }
    }

    private static byte[] simple(int ordinal,int priceVariant) {
        long sec = now().getEpochSecond();
        return packet(token(ordinal),sec,sec,12500+priceVariant,1,123,10,15,0);
    }

    private static List<UUID> dbIds(MarketQaSupport fixture) {
        return fixture.jdbc.query("SELECT id FROM " + fixture.table("market_observation"),(rs,i) -> rs.getObject(1,UUID.class));
    }

    private static String sqlState(Throwable problem) {
        for (Throwable t=problem;t!=null && t.getCause()!=t;t=t.getCause()) {
            if (t instanceof java.sql.SQLException sql) return sql.getSQLState();
        }
        return null;
    }
}
