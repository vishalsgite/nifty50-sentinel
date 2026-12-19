package com.zerored.sentinel.intelligence;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.zerored.sentinel.config.SentinelSettings;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.zerored.sentinel.intelligence.CalculationLedger.instant;
import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Component
@DependsOnDatabaseInitialization
public final class CalculationDispatch implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CalculationDispatch.class);
    private final JdbcTemplate jdbc;
    private final String schema;
    private final int batch;
    private final int attempts;
    private final Duration delay;
    private final Duration retry;
    private final Duration lease;
    private final ScheduledThreadPoolExecutor executor;

    public record Work(String kind, UUID subject, String variant, Instant market, UUID source,
                       Instant retainUntil, long generation, UUID fence, Repair repair) {}

    public record Repair(Instant before, Cursor cursor) {}
    public record Cursor(Instant market, String variant) {}

    public static final class ClaimLost extends IllegalStateException {
        ClaimLost() { super("Calculation work claim is no longer current"); }
    }

    public CalculationDispatch(JdbcTemplate jdbc, SentinelSettings config,
                               @Value("${sentinel.calculations.workers:2}") int workers,
                               @Value("${sentinel.calculations.batch:16}") int batch,
                               @Value("${sentinel.calculations.attempts:6}") int attempts,
                               @Value("${sentinel.calculations.poll:250ms}") Duration delay,
                               @Value("${sentinel.calculations.retry:1s}") Duration retry,
                               @Value("${sentinel.calculations.lease:45s}") Duration lease) {
        if (workers < 1 || workers > 4 || batch < 1 || batch > 100 || attempts < 1 || attempts > 20
                || !bounded(delay, 50, 10_000) || !bounded(retry, 100, 30_000) || !bounded(lease, 20_000, 300_000)) {
            throw new IllegalArgumentException("Invalid calculation dispatch settings");
        }
        this.jdbc = jdbc;
        schema = config.storage().schema() + ".";
        this.batch = batch;
        this.attempts = attempts;
        this.delay = delay;
        this.retry = retry;
        this.lease = lease;
        executor = new ScheduledThreadPoolExecutor(workers, Thread.ofPlatform().name("sentinel-calculations-", 1).factory());
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    public void register(List<String> kinds, Instant expires, Duration cadence, Runnable witness, Consumer<Work> handler) {
        int seconds = Math.toIntExact(cadence.toSeconds());
        if (seconds < 1 || seconds > 300 || !cadence.equals(Duration.ofSeconds(seconds))) {
            throw new IllegalArgumentException("Invalid whole-second valuation cadence");
        }
        for (String kind : kinds) {
            jdbc.update(query("""
                INSERT INTO @calculation_dispatch_grant(kind,until_at,cadence_seconds) VALUES (?,?,?)
                ON CONFLICT(kind) DO UPDATE SET until_at=EXCLUDED.until_at,cadence_seconds=EXCLUDED.cadence_seconds
                """), kind, sql(expires), seconds);
        }
        executor.scheduleWithFixedDelay(() -> poll(kinds, expires, witness, handler),
                0, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void poll(List<String> kinds, Instant expires, Runnable witness, Consumer<Work> handler) {
        try {
            var now = instant(jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class));
            if (!now.isBefore(expires)) return;
            // Witness every poll, including a restart after persistence but before a prior witness.
            witness.run();
            jdbc.update(query("""
                DELETE FROM @calculation_work WHERE ctid IN (
                    SELECT ctid FROM @calculation_work WHERE retain_until<=clock_timestamp()
                    ORDER BY retain_until LIMIT 64 FOR UPDATE SKIP LOCKED)
                """));
            jdbc.update(query("""
                WITH exhausted AS (
                    SELECT ctid FROM @calculation_work WHERE terminal IS NULL AND attempts>=?
                    AND lease_until<=clock_timestamp() LIMIT 64 FOR UPDATE SKIP LOCKED)
                UPDATE @calculation_work w SET terminal='ATTEMPTS_EXHAUSTED',fence=NULL,lease_until=NULL
                FROM exhausted WHERE w.ctid=exhausted.ctid
                """),attempts);
            for (int n = 0; n < batch && !Thread.currentThread().isInterrupted(); n++) {
                var work = claim(kinds);
                if (work == null) break;
                try {
                    handler.accept(work);
                    complete(work);
                } catch (ClaimLost superseded) {
                    releaseSuperseded(work);
                } catch (IllegalArgumentException unqualified) {
                    failed(work, "UNQUALIFIED_SOURCE");
                } catch (RuntimeException transientFailure) {
                    failed(work, null);
                    LOG.warn("Calculation work will be retried or retained for reconciliation ({})",
                            transientFailure.getClass().getSimpleName());
                }
            }
        } catch (RuntimeException failure) {
            LOG.warn("Calculation dispatch checkpoint unavailable ({})", failure.getClass().getSimpleName());
        }
    }

    private Work claim(List<String> kinds) {
        String marks = String.join(",", java.util.Collections.nCopies(kinds.size(), "?"));
        var args = new java.util.ArrayList<Object>(kinds);
        args.add(attempts);
        args.add(UUID.randomUUID());
        args.add(lease.toMillis());
        return jdbc.query(query("""
            WITH ready AS (
                SELECT kind,subject,variant,market_cut FROM @calculation_work
                WHERE kind IN (%s) AND terminal IS NULL AND attempts<? AND available_at<=clock_timestamp()
                  AND retain_until>clock_timestamp() AND (lease_until IS NULL OR lease_until<=clock_timestamp())
                ORDER BY available_at,market_cut,kind,subject,variant LIMIT 1 FOR UPDATE SKIP LOCKED)
            UPDATE @calculation_work w SET attempts=w.attempts+1,fence=?, lease_until=clock_timestamp()+?*interval '1 millisecond'
            FROM ready WHERE (w.kind,w.subject,w.variant,w.market_cut)=(ready.kind,ready.subject,ready.variant,ready.market_cut)
            RETURNING w.*
            """.formatted(marks)), (rs, i) -> new Work(rs.getString("kind"), rs.getObject("subject", UUID.class),
                rs.getString("variant"), instant(rs.getObject("market_cut", OffsetDateTime.class)),
                rs.getObject("source_id", UUID.class), instant(rs.getObject("retain_until", OffsetDateTime.class)),
                rs.getLong("generation"), rs.getObject("fence", UUID.class),
                rs.getObject("repair_generation",Long.class)==null
                        || rs.getLong("generation")!=rs.getLong("repair_generation")?null:repair(rs)), args.toArray()).stream().findFirst().orElse(null);
    }

    static Repair repair(java.sql.ResultSet rs) throws java.sql.SQLException {
        var before=instant(rs.getObject("repair_before",OffsetDateTime.class));
        var market=rs.getObject("repair_market",OffsetDateTime.class);
        return new Repair(before,market==null?null:new Cursor(instant(market),rs.getString("repair_variant")));
    }

    // Release only after the whole page has a durable outcome. A crash inside the page may replay
    // its remaining work, with the original frozen input cut and logical successor identities.
    public void continueAfter(Work work, Cursor cursor, int repaired, int unavailable) {
        int updated=jdbc.update(query("""
            UPDATE @calculation_work SET repair_market=?,repair_variant=?,
                repaired_count=repaired_count+?,unavailable_count=unavailable_count+?,
                fence=NULL,lease_until=NULL,attempts=0,available_at=clock_timestamp()
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
              AND source_id=? AND lease_until>clock_timestamp() AND retain_until>clock_timestamp()
            """),sql(cursor.market()),cursor.variant(),repaired,unavailable,work.kind(),work.subject(),
                work.variant(),sql(work.market()),work.fence(),work.generation(),work.source());
        if (updated!=1) throw new ClaimLost();
    }

    private void complete(Work work) {
        int deleted = jdbc.update(query("""
            DELETE FROM @calculation_work WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
                AND lease_until>clock_timestamp()
            """), work.kind(), work.subject(), work.variant(), sql(work.market()), work.fence(), work.generation());
        if (deleted == 0) releaseSuperseded(work);
    }

    private void failed(Work work, String terminal) {
        int updated = jdbc.update(query("""
            UPDATE @calculation_work SET fence=NULL,lease_until=NULL,
                available_at=clock_timestamp()+?*least(attempts,10)*interval '1 millisecond',
                terminal=CASE WHEN ?::text IS NOT NULL THEN ? WHEN attempts>=? THEN 'ATTEMPTS_EXHAUSTED' END
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
            """), retry.toMillis(), terminal, terminal, attempts, work.kind(), work.subject(), work.variant(),
                sql(work.market()), work.fence(), work.generation());
        if (updated == 0) releaseSuperseded(work);
    }

    private void releaseSuperseded(Work work) {
        jdbc.update(query("""
            UPDATE @calculation_work SET fence=NULL,lease_until=NULL
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation<>?
            """), work.kind(), work.subject(), work.variant(), sql(work.market()), work.fence(), work.generation());
    }

    private String query(String sql) { return sql.replace("@", schema); }

    private static boolean bounded(Duration duration, long min, long max) {
        return duration != null && duration.compareTo(Duration.ofMillis(min)) >= 0
                && duration.compareTo(Duration.ofMillis(max)) <= 0;
    }

    @PreDestroy
    @Override
    public void close() {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(20, TimeUnit.SECONDS)) LOG.warn("Calculation workers still stopping");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
