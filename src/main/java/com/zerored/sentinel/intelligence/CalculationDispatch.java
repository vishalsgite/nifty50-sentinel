package com.zerored.sentinel.intelligence;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Function;

import com.zerored.sentinel.config.SentinelSettings;
import io.micrometer.core.instrument.MeterRegistry;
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
    private final int marketPage;
    private final Duration delay;
    private final Duration retry;
    private final Duration lease;
    private final Duration reconciliationDelay;
    private final MeterRegistry metrics;
    private final int poolSize;
    private final int calculationConnections;
    private final Semaphore coordination;
    private final Set<String> registered = new HashSet<>();
    private final ScheduledThreadPoolExecutor live;
    private final ScheduledThreadPoolExecutor price;
    private final ScheduledThreadPoolExecutor background;
    private final ScheduledThreadPoolExecutor marketDiscovery;
    private final ScheduledThreadPoolExecutor sourceDiscovery;
    private final ScheduledThreadPoolExecutor publication;

    public enum Completion { ACKNOWLEDGE, CHECKPOINTED }

    public record Work(String kind, UUID subject, String variant, Instant market, UUID source,
                       Instant retainUntil, long generation, UUID fence, Repair repair, Instant dirtyFrom,
                       boolean background) {
        public Work(String kind, UUID subject, String variant, Instant market, UUID source,
                    Instant retainUntil, long generation, UUID fence, Repair repair, Instant dirtyFrom) {
            this(kind,subject,variant,market,source,retainUntil,generation,fence,repair,dirtyFrom,false);
        }
    }

    public record Repair(Instant before, Cursor cursor) {}
    public record Cursor(Instant market, String variant) {}

    public static final class ClaimLost extends IllegalStateException {
        ClaimLost() { super("Calculation work claim is no longer current"); }
    }

    public static final class PublicationPending extends IllegalStateException {
        PublicationPending() { super("Calculation result is awaiting a durable witness"); }
    }

    private static final String ALL_RESULTS_WITNESSED = """
            AND NOT EXISTS (SELECT 1 FROM @calculation_revision r
                WHERE r.dispatch_kind=w.kind AND r.subject=w.subject AND r.dispatch_variant=w.variant
                  AND r.dispatch_market_cut=w.market_cut AND r.dispatch_source_id=w.source_id
                  AND r.dispatch_generation=w.generation AND r.dispatch_grant_id=w.lease_grant_id
                  AND r.known_at IS NULL AND r.publication_abandoned_at IS NULL)
            """;

    public CalculationDispatch(JdbcTemplate jdbc, SentinelSettings config, MeterRegistry metrics,
                               @Value("${sentinel.calculations.workers:2}") int workers,
                               @Value("${sentinel.calculations.background-workers:2}") int backgroundWorkers,
                               @Value("${sentinel.calculations.coordination-concurrency:2}") int coordinationConcurrency,
                               @Value("${spring.datasource.hikari.maximum-pool-size:8}") int poolSize,
                               @Value("${sentinel.calculations.reconciliation-poll:250ms}") Duration reconciliationDelay,
                               @Value("${sentinel.calculations.batch:16}") int batch,
                               @Value("${sentinel.calculations.attempts:6}") int attempts,
                               @Value("${sentinel.calculations.market-reconcile-page:256}") int marketPage,
                               @Value("${sentinel.calculations.poll:250ms}") Duration delay,
                               @Value("${sentinel.calculations.retry:1s}") Duration retry,
                               @Value("${sentinel.calculations.lease:45s}") Duration lease) {
        if (workers < 2 || workers > 4 || backgroundWorkers < 1 || backgroundWorkers > 4
                || coordinationConcurrency < 1 || coordinationConcurrency > 4
                || !bounded(reconciliationDelay, 50, 10_000)
                || batch < 1 || batch > 100 || attempts < 1 || attempts > 20
                || marketPage < 1 || marketPage > 1024 || !bounded(delay, 50, 10_000) || !bounded(retry, 100, 30_000) || !bounded(lease, 20_000, 300_000)) {
            throw new IllegalArgumentException("Invalid calculation dispatch settings");
        }
        this.jdbc = jdbc;
        schema = config.storage().schema() + ".";
        this.batch = batch;
        this.attempts = attempts;
        this.marketPage = marketPage;
        this.delay = delay;
        this.retry = retry;
        this.lease = lease;
        this.metrics = metrics;
        this.poolSize = poolSize;
        this.reconciliationDelay = reconciliationDelay;
        calculationConnections = workers + backgroundWorkers + coordinationConcurrency;
        coordination = new Semaphore(coordinationConcurrency,true);
        live = executor("live", workers - 1);
        price = executor("price",1);
        background = executor("repair", backgroundWorkers);
        marketDiscovery = executor("market-discovery",2);
        sourceDiscovery = executor("source-discovery",1);
        publication = executor("publication",1);
    }

    private static ScheduledThreadPoolExecutor executor(String role, int size) {
        var executor = new ScheduledThreadPoolExecutor(size, Thread.ofPlatform().name("sentinel-calculation-"+role+"-",1).factory());
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    private static void schedule(ScheduledThreadPoolExecutor executor, Runnable task, Duration interval) {
        executor.scheduleWithFixedDelay(task,0,interval.toMillis(),TimeUnit.MILLISECONDS);
    }

    public void register(List<String> kinds, Instant expires, Duration cadence, Runnable witness, Consumer<Work> handler) {
        register(kinds,expires,cadence,() -> {},witness,work -> {
            handler.accept(work);
            return Completion.ACKNOWLEDGE;
        });
    }

    public synchronized void register(List<String> kinds, Instant expires, Duration cadence,
                                      Runnable reconcile, Runnable witness, Function<Work,Completion> handler) {
        if (calculationConnections + 2 > poolSize) {
            throw new IllegalArgumentException("Calculation concurrency must leave at least two JDBC connections for other work");
        }
        int seconds = Math.toIntExact(cadence.toSeconds());
        if (seconds < 1 || seconds > 300 || !cadence.equals(Duration.ofSeconds(seconds))) {
            throw new IllegalArgumentException("Invalid whole-second valuation cadence");
        }
        if (kinds.isEmpty() || !Set.of("LIVE","PRICE","HISTORY","FINANCIAL").containsAll(kinds)) {
            throw new IllegalArgumentException("Invalid calculation lanes");
        }
        boolean first=registered.isEmpty();
        boolean added=false;
        for (String kind : kinds) {
            jdbc.update(query("""
                WITH registered AS (
                    INSERT INTO @calculation_dispatch_registration(kind) VALUES (?) ON CONFLICT DO NOTHING RETURNING kind)
                INSERT INTO @calculation_dispatch_grant(kind,until_at,cadence_seconds)
                SELECT kind,?,? FROM registered ON CONFLICT DO NOTHING
                """), kind, sql(expires), seconds);
            if (!registered.add(kind)) continue;
            added=true;
            if ("LIVE".equals(kind) || "PRICE".equals(kind)) {
                schedule(marketDiscovery,() -> coordinate("source-"+kind,() -> reconcileMarket(kind)),reconciliationDelay);
                var current="LIVE".equals(kind)?live:price;
                for (int worker=0; worker<current.getCorePoolSize(); worker++) {
                    schedule(current,() -> execute(List.of(kind),false,batch,handler),delay);
                }
                if ("LIVE".equals(kind)) {
                    schedule(background,() -> execute(List.of(kind),true,1,handler),delay);
                }
            } else {
                schedule(background,() -> execute(List.of(kind),false,1,handler),delay);
            }
        }
        if (first) schedule(publication,() -> coordinate("expiry",this::retireWork),reconciliationDelay);
        if (added) {
            schedule(sourceDiscovery,() -> coordinate("source",reconcile),reconciliationDelay);
            schedule(publication,() -> coordinate("publication",witness),reconciliationDelay);
        }
    }

    private void reconcileMarket(String kind) {
        int checked=jdbc.queryForObject(query("SELECT @reconcile_witnessed_market(?,?)"),Integer.class,kind,marketPage);
        metrics.counter("sentinel.calculation.source.checked","lane",kind).increment(checked);
    }

    private void coordinate(String stage, Runnable action) {
        try {
            if (!coordination.tryAcquire(100,TimeUnit.MILLISECONDS)) {
                metrics.counter("sentinel.calculation.coordination.delayed","stage",stage).increment();
                return;
            }
            try {
                metrics.timer("sentinel.calculation.coordination","stage",stage).record(action);
            } finally {
                coordination.release();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            LOG.warn("Calculation coordination ({}) unavailable ({})",stage,failure.getClass().getSimpleName());
        }
    }

    private void retireWork() {
        jdbc.update(query("""
            WITH expired AS (
                DELETE FROM @calculation_work WHERE ctid IN (
                    SELECT ctid FROM @calculation_work WHERE retain_until<=clock_timestamp()
                    ORDER BY retain_until LIMIT 64 FOR UPDATE SKIP LOCKED)
                RETURNING *)
            INSERT INTO @calculation_work_outcome(kind,subject,variant,market_cut,source_id,generation,
                disposition,repaired_count,unavailable_count,source_available_at,generation_seen_at,first_claimed_at)
            SELECT kind,subject,variant,market_cut,source_id,generation,'EXPIRED',repaired_count,unavailable_count,source_available_at,generation_seen_at,first_claimed_at
            FROM expired ON CONFLICT DO NOTHING
            """));
        jdbc.update(query("""
            WITH exhausted AS (
                SELECT ctid FROM @calculation_work WHERE terminal IS NULL AND attempts>=?
                AND lease_until<=clock_timestamp() LIMIT 64 FOR UPDATE SKIP LOCKED)
            UPDATE @calculation_work w SET terminal='ATTEMPTS_EXHAUSTED',fence=NULL,lease_until=NULL
            FROM exhausted WHERE w.ctid=exhausted.ctid
            """),attempts);
    }

    private void execute(List<String> kinds, boolean repairOnly, int claimBudget, Function<Work,Completion> handler) {
        try {
            for (int n = 0; n < claimBudget && !Thread.currentThread().isInterrupted(); n++) {
                var work = claim(kinds,repairOnly);
                if (work == null) break;
                try {
                    var completion=metrics.timer("sentinel.calculation.handler","lane",work.kind(),
                            "repair",Boolean.toString(repairOnly)).record(() -> handler.apply(work));
                    if (completion==Completion.ACKNOWLEDGE) complete(work);
                } catch (PublicationPending pending) {
                    deferPublication(work);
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

    private Work claim(List<String> kinds, boolean repairOnly) {
        String marks = String.join(",", java.util.Collections.nCopies(kinds.size(), "?"));
        var args = new java.util.ArrayList<Object>(kinds);
        args.add(attempts);
        args.add(repairOnly);
        args.add(UUID.randomUUID());
        args.add(lease.toMillis());
        return jdbc.query(query("""
            WITH ready AS (
                SELECT w.kind,w.subject,w.variant,w.market_cut,g.grant_id
                FROM @calculation_work w JOIN @calculation_dispatch_grant g ON g.kind=w.kind
                WHERE w.kind IN (%s) AND w.terminal IS NULL AND w.attempts<? AND w.available_at<=clock_timestamp()
                  AND (w.kind<>'LIVE' OR COALESCE(w.background_generation=w.generation AND w.background_grant_id=g.grant_id,false)=?)
                  AND g.until_at>clock_timestamp() AND w.retain_until>clock_timestamp()
                  AND (w.lease_until IS NULL OR w.lease_until<=clock_timestamp() OR w.lease_grant_id IS DISTINCT FROM g.grant_id)
                ORDER BY w.available_at,w.market_cut,w.kind,
                    CASE WHEN w.kind='LIVE' AND w.variant='1' THEN 0 ELSE 1 END,w.subject,w.variant
                LIMIT 1 FOR UPDATE OF w SKIP LOCKED)
            UPDATE @calculation_work w SET attempts=w.attempts+1,fence=?,lease_grant_id=ready.grant_id,
                lease_until=clock_timestamp()+?*interval '1 millisecond',
                first_claimed_at=COALESCE(w.first_claimed_at,clock_timestamp())
            FROM ready WHERE (w.kind,w.subject,w.variant,w.market_cut)=(ready.kind,ready.subject,ready.variant,ready.market_cut)
            RETURNING w.*,clock_timestamp() AS claimed_at
            """.formatted(marks)), (rs, i) -> {
                var kind=rs.getString("kind");
                var claimed=nullableInstant(rs,"claimed_at");
                var available=nullableInstant(rs,"available_at");
                metrics.timer("sentinel.calculation.due.to.claim","lane",kind,
                        "repair",Boolean.toString(repairOnly)).record(Duration.between(available,claimed));
                return new Work(kind,rs.getObject("subject",UUID.class),
                rs.getString("variant"), instant(rs.getObject("market_cut", OffsetDateTime.class)),
                rs.getObject("source_id", UUID.class), instant(rs.getObject("retain_until", OffsetDateTime.class)),
                rs.getLong("generation"), rs.getObject("fence", UUID.class),
                currentRepair(rs),nullableInstant(rs,"dirty_from"),repairOnly);
            }, args.toArray()).stream().findFirst().orElse(null);
    }

    private static Instant nullableInstant(java.sql.ResultSet rs,String column) throws java.sql.SQLException {
        var value=rs.getObject(column,OffsetDateTime.class);
        return value==null?null:instant(value);
    }

    static Repair currentRepair(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getLong("generation")!=rs.getLong("repair_generation")
                || !java.util.Objects.equals(rs.getObject("repair_grant_id"),rs.getObject("lease_grant_id"))) return null;
        return repair(rs);
    }

    static Repair repair(java.sql.ResultSet rs) throws java.sql.SQLException {
        var before=instant(rs.getObject("repair_before",OffsetDateTime.class));
        var market=rs.getObject("repair_market",OffsetDateTime.class);
        return new Repair(before,market==null?null:new Cursor(instant(market),rs.getString("repair_variant")));
    }

    public void deferLiveRepair(Work work) {
        int updated=jdbc.update(query("""
            UPDATE @calculation_work w SET background_generation=generation,background_grant_id=lease_grant_id,
                fence=NULL,lease_until=NULL,attempts=0,available_at=clock_timestamp()
            WHERE kind='LIVE' AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
              AND repair_generation=generation AND repair_grant_id=lease_grant_id AND source_id=?
              AND lease_until>clock_timestamp() AND retain_until>clock_timestamp()
              AND EXISTS (SELECT 1 FROM @calculation_dispatch_grant g WHERE g.kind=w.kind
                          AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
            %s
            """.formatted(ALL_RESULTS_WITNESSED)),work.subject(),work.variant(),sql(work.market()),work.fence(),work.generation(),work.source());
        if (updated!=1) checkPendingPublication(work);
    }

    // Release only after the whole page has a durable outcome. A crash inside the page may replay
    // its remaining work, with the original frozen input cut and logical successor identities.
    public void continueAfter(Work work, Cursor cursor, int repaired, int unavailable) {
        int updated=jdbc.update(query("""
            UPDATE @calculation_work w SET repair_market=?,repair_variant=?,
                repaired_count=repaired_count+?,unavailable_count=unavailable_count+?,
                fence=NULL,lease_until=NULL,attempts=0,available_at=clock_timestamp()
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
              AND source_id=? AND lease_until>clock_timestamp() AND retain_until>clock_timestamp()
              AND EXISTS (SELECT 1 FROM @calculation_dispatch_grant g WHERE g.kind=w.kind
                          AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
            %s
            """.formatted(ALL_RESULTS_WITNESSED)),sql(cursor.market()),cursor.variant(),repaired,unavailable,work.kind(),work.subject(),
                work.variant(),sql(work.market()),work.fence(),work.generation(),work.source());
        if (updated!=1) checkPendingPublication(work);
    }

    public void finishRepairPage(Work work, int repaired, int unavailable) {
        recordCompletion(work,repaired,unavailable);
    }

    private void complete(Work work) {
        recordCompletion(work,0,0);
    }

    private void recordCompletion(Work work,int repaired,int unavailable) {
        int deleted = jdbc.update(query("""
            WITH done AS (
                DELETE FROM @calculation_work w
                WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
                  AND lease_until>clock_timestamp() AND retain_until>clock_timestamp()
                  AND EXISTS (SELECT 1 FROM @calculation_dispatch_grant g WHERE g.kind=w.kind
                              AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
                %s
                RETURNING *)
            INSERT INTO @calculation_work_outcome(kind,subject,variant,market_cut,source_id,generation,
                disposition,repaired_count,unavailable_count,source_available_at,generation_seen_at,first_claimed_at)
            SELECT kind,subject,variant,market_cut,source_id,generation,'COMPLETED',repaired_count+?,unavailable_count+?,
                source_available_at,generation_seen_at,first_claimed_at
            FROM done ON CONFLICT DO NOTHING
            """.formatted(ALL_RESULTS_WITNESSED)), work.kind(), work.subject(), work.variant(), sql(work.market()), work.fence(), work.generation(),repaired,unavailable);
        if (deleted==0) checkPendingPublication(work);
    }

    private void checkPendingPublication(Work work) {
        var witnessed=jdbc.query(query("""
                SELECT true FROM @calculation_work w
                WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
                %s
                """.formatted(ALL_RESULTS_WITNESSED)),(rs,i)->rs.getBoolean(1),
                work.kind(),work.subject(),work.variant(),sql(work.market()),work.fence(),work.generation());
        if (witnessed.isEmpty()&&deferPublication(work)==1) throw new PublicationPending();
        throw new ClaimLost();
    }

    private int deferPublication(Work work) {
        return jdbc.update(query("""
                UPDATE @calculation_work SET fence=NULL,lease_until=NULL,attempts=greatest(0,attempts-1),
                    available_at=clock_timestamp()+?*interval '1 millisecond'
                WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
                """),retry.toMillis(),work.kind(),work.subject(),work.variant(),sql(work.market()),
                work.fence(),work.generation());
    }

    private void failed(Work work, String terminal) {
        int updated = jdbc.update(query("""
            UPDATE @calculation_work w SET fence=NULL,lease_until=NULL,
                available_at=clock_timestamp()+?*least(attempts,10)*interval '1 millisecond',
                terminal=CASE WHEN ?::text IS NOT NULL THEN ? WHEN attempts>=? THEN 'ATTEMPTS_EXHAUSTED' END
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND generation=?
              AND EXISTS (SELECT 1 FROM @calculation_dispatch_grant g WHERE g.kind=w.kind
                          AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
            """), retry.toMillis(), terminal, terminal, attempts, work.kind(), work.subject(), work.variant(),
                sql(work.market()), work.fence(), work.generation());
        if (updated == 0) releaseSuperseded(work);
    }

    private void releaseSuperseded(Work work) {
        jdbc.update(query("""
            UPDATE @calculation_work w SET fence=NULL,lease_until=NULL
            WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND fence=? AND
                (generation<>? OR NOT EXISTS (SELECT 1 FROM @calculation_dispatch_grant g WHERE g.kind=w.kind
                    AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp()))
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
        var executors=List.of(live,price,background,marketDiscovery,sourceDiscovery,publication);
        executors.forEach(ScheduledThreadPoolExecutor::shutdownNow);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        try {
            for (var executor:executors) {
                if (!executor.awaitTermination(Math.max(0,deadline-System.nanoTime()),TimeUnit.NANOSECONDS)) {
                    LOG.warn("Calculation workers still stopping");
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
