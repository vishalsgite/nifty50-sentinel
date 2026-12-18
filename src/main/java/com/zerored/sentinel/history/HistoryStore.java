package com.zerored.sentinel.history;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.history.History.*;

final class HistoryStore {
    private static final UUID BASE = new UUID(0, 0);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final String schema;

    record Claim(UUID id, UUID fence, Window window, int attempt) {}
    record JobStatus(UUID id, boolean cancelled, int windows, int done, int leased) {}
    record Coverage(int expected, int accepted, List<Instant> missing, List<Instant> conflicting, int duplicates,
                    int rejected, int partial, String reason) {}
    record Report(UUID windowId, LocalDate date, UUID listing, Interval interval, Disposition disposition,
                  Instant knownAt, Coverage coverage) {}
    private record Head(UUID id, UUID edition, String calendar, Instant end, Candle candle) {}

    HistoryStore(JdbcTemplate jdbc, PlatformTransactionManager manager, String schema) {
        if (!schema.matches("sentinel[a-z0-9_]{0,46}")) throw new IllegalArgumentException("Invalid Sentinel schema");
        this.jdbc = jdbc;
        this.schema = schema;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(15);
        readTx = new TransactionTemplate(manager);
        readTx.setReadOnly(true);
        readTx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        readTx.setTimeout(15);
    }

    UUID submit(Plan plan, List<Window> windows, int queueCap, Instant rightEnds) {
        var canonical = new Plan(plan.id(), plan.mode(), plan.from(), plan.toExclusive(),
                new java.util.LinkedHashSet<>(plan.listings().stream().sorted().toList()),
                new java.util.LinkedHashSet<>(plan.intervals().stream().sorted().toList()),
                plan.referenceKnownBefore(), plan.priority(), plan.notBefore());
        String body = json(canonical);
        String sha = digest(body);
        return tx.execute(ignored -> {
            lock("queue");
            var previous = jdbc.query(q("SELECT intent_sha256 FROM @history_job WHERE id=?"),
                    (rs, i) -> rs.getString(1), plan.id());
            if (!previous.isEmpty()) {
                if (!sha.equals(previous.getFirst())) throw new IllegalArgumentException("Job id already binds another intent");
                return plan.id();
            }
            long active = jdbc.queryForObject(q("""
                    SELECT count(*) FROM @history_window w WHERE w.state <> 'DONE'
                    AND EXISTS (SELECT 1 FROM @history_job_window jw JOIN @history_job j ON j.id=jw.job_id
                                WHERE jw.window_id=w.id AND j.cancelled_at IS NULL)
                    """), Long.class);
            var scheduled = new java.util.HashSet<UUID>();
            var windowRows = new ArrayList<Object[]>();
            var links = new ArrayList<Object[]>();
            var exclusions = new ArrayList<Object[]>();
            // Only REPAIR filters already-qualified base windows. RECONCILE is an explicit refresh.
            var completed = plan.mode() == Mode.REPAIR ? completedBase(windows) : java.util.Map.<UUID,UUID>of();
            for (Window window : windows) {
                UUID base = key(window, BASE);
                UUID reusable = completed.get(base);
                UUID id = reusable == null ? key(window,window.refresh() == null ? BASE : window.refresh()) : reusable;
                if (reusable == null) {
                    windowRows.add(new Object[]{id, json(window), sourceKey(window), base, plan.priority(), window.excluded() == null ? "WAITING" : "DONE"});
                    if (window.excluded() == null) scheduled.add(id);
                    if (window.excluded() != null) {
                        var coverage = new Coverage(0, 0, List.of(), List.of(), 0, 0, 0, window.reason());
                        exclusions.add(new Object[]{id, window.excluded().name(), json(coverage), sql(rightEnds)});
                    }
                }
                links.add(new Object[]{plan.id(), id});
            }
            if (active + additionalWaiting(scheduled) > queueCap) throw new IllegalArgumentException("Historical queue is full");
            jdbc.update(q("INSERT INTO @history_job (id,intent_sha256,intent,run_after) VALUES (?,?,?::jsonb,coalesce(?,clock_timestamp()))"),
                    plan.id(),sha,body,sql(plan.notBefore()));
            jdbc.batchUpdate(q("""
                    INSERT INTO @history_window AS w (id,intent,source_key,plan_key,priority,state) VALUES (?,?::jsonb,?,?,?,?)
                    ON CONFLICT (id) DO UPDATE SET priority=greatest(w.priority,EXCLUDED.priority)
                        WHERE w.state<>'DONE' AND w.priority<EXCLUDED.priority
                    """), windowRows);
            jdbc.batchUpdate(q("""
                    INSERT INTO @history_result(window_id,disposition,coverage,acquired_at,retain_until)
                    VALUES (?,?,?::jsonb,clock_timestamp(),?) ON CONFLICT DO NOTHING
                    """), exclusions);
            jdbc.batchUpdate(q("INSERT INTO @history_job_window VALUES (?,?) ON CONFLICT DO NOTHING"), links);
            return plan.id();
        });
    }

    private long additionalWaiting(java.util.Set<UUID> ids) {
        if (ids.isEmpty()) return 0;
        return jdbc.queryForObject(q("""
                SELECT count(*) FROM unnest(CAST(? AS uuid[])) requested(id)
                LEFT JOIN @history_window w ON w.id=requested.id
                WHERE w.id IS NULL OR (w.state<>'DONE' AND NOT EXISTS (
                    SELECT 1 FROM @history_job_window jw JOIN @history_job j ON j.id=jw.job_id
                    WHERE jw.window_id=w.id AND j.cancelled_at IS NULL))
                """),Long.class,(Object)ids.toArray(UUID[]::new));
    }

    private java.util.Map<UUID,UUID> completedBase(List<Window> windows) {
        UUID[] ids = windows.stream().map(w -> key(w, BASE)).distinct().toArray(UUID[]::new);
        var completed = new HashMap<UUID,UUID>();
        jdbc.query(q("""
                SELECT latest.plan_key,latest.window_id FROM (
                    SELECT DISTINCT ON (w.plan_key) w.plan_key,r.window_id,r.disposition,r.retain_until
                    FROM @history_window w JOIN @history_result r ON r.window_id=w.id
                    WHERE w.plan_key=ANY(?) AND r.witnessed_at IS NOT NULL
                    ORDER BY w.plan_key,r.witnessed_at DESC,r.window_id
                ) latest WHERE latest.disposition='COMPLETE' AND latest.retain_until>clock_timestamp()
                """),rs -> {
            completed.put(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class));
        },(Object) ids);
        return completed;
    }

    private static UUID key(Window window, UUID refresh) {
        var identity = java.util.Arrays.asList(window.provider(), window.basis(), window.interval(), window.date(),
                window.listing(), window.instrument(), window.calendarSha256(), window.requestFrom(), window.requestTo(),
                window.excluded(), window.reason(), refresh);
        return UUID.nameUUIDFromBytes(json(identity).getBytes(StandardCharsets.UTF_8));
    }

    private static UUID sourceKey(Window window) {
        return UUID.nameUUIDFromBytes(json(java.util.Arrays.asList(window.provider(),window.basis(),
                window.interval(),window.date(),window.listing())).getBytes(StandardCharsets.UTF_8));
    }

    Claim claim(Duration lease) {
        UUID fence = UUID.randomUUID();
        return tx.execute(ignored -> {
            lock("claim");
            jdbc.update(q("""
                    UPDATE @history_window SET state='WAITING',fence=NULL,lease_until=NULL WHERE id IN (
                        SELECT w.id FROM @history_window w
                        WHERE w.state='LEASED' AND w.lease_until<=clock_timestamp()
                        AND NOT EXISTS (SELECT 1 FROM @history_job_window jw JOIN @history_job j ON j.id=jw.job_id
                                        WHERE jw.window_id=w.id AND j.cancelled_at IS NULL)
                        LIMIT 256 FOR UPDATE OF w SKIP LOCKED)
                    """));
            return jdbc.query(q("""
                WITH chosen AS (
                    SELECT w.id FROM @history_window w
                    WHERE (w.state='WAITING' AND w.available_at<=clock_timestamp()
                        OR w.state='LEASED' AND w.lease_until<=clock_timestamp())
                    AND NOT EXISTS (SELECT 1 FROM @history_window owner WHERE owner.source_key=w.source_key
                                    AND owner.state='LEASED' AND owner.id<>w.id)
                    AND EXISTS (SELECT 1 FROM @history_job_window jw JOIN @history_job j ON j.id=jw.job_id
                                WHERE jw.window_id=w.id AND j.cancelled_at IS NULL AND j.run_after<=clock_timestamp())
                    ORDER BY w.priority DESC,w.available_at,w.id LIMIT 1 FOR UPDATE OF w SKIP LOCKED
                )
                UPDATE @history_window w SET state='LEASED', fence=?, attempts=w.attempts+1,
                    lease_until=clock_timestamp()+?*interval '1 millisecond'
                FROM chosen WHERE w.id=chosen.id RETURNING w.id,w.intent,w.attempts
                """), (rs, i) -> new Claim(rs.getObject(1, UUID.class), fence,
                decode(rs.getString(2), Window.class), rs.getInt(3)), fence, lease.toMillis()).stream().findFirst().orElse(null);
        });
    }

    boolean active(Claim claim) {
        return Boolean.TRUE.equals(jdbc.queryForObject(q("""
                SELECT EXISTS (SELECT 1 FROM @history_window w JOIN @history_job_window jw ON jw.window_id=w.id
                    JOIN @history_job j ON j.id=jw.job_id WHERE w.id=? AND w.fence=?
                    AND w.lease_until>clock_timestamp() AND j.cancelled_at IS NULL AND j.run_after<=clock_timestamp())
                """),Boolean.class,claim.id(),claim.fence()));
    }

    boolean cancel(UUID job) {
        return jdbc.update(q("UPDATE @history_job SET cancelled_at=clock_timestamp() WHERE id=? AND cancelled_at IS NULL"),
                job) == 1;
    }

    JobStatus status(UUID job) {
        return jdbc.query(q("""
                SELECT j.id, j.cancelled_at IS NOT NULL, count(w.id), count(*) FILTER (WHERE w.state='DONE'),
                       count(*) FILTER (WHERE w.state='LEASED')
                FROM @history_job j LEFT JOIN @history_job_window jw ON jw.job_id=j.id
                    LEFT JOIN @history_window w ON w.id=jw.window_id
                WHERE j.id=? GROUP BY j.id,j.cancelled_at
                """), (rs, i) -> new JobStatus(rs.getObject(1, UUID.class), rs.getBoolean(2), rs.getInt(3),
                rs.getInt(4), rs.getInt(5)), job).stream().findFirst().orElse(null);
    }

    boolean permit(String provider, int requestsPerSecond) {
        return tx.execute(ignored -> {
            jdbc.update(q("""
                    INSERT INTO @history_request_budget VALUES (?,clock_timestamp()) ON CONFLICT DO NOTHING
                    """), provider);
            return jdbc.update(q("""
                    UPDATE @history_request_budget SET next_request_at=clock_timestamp()+?*interval '1 millisecond'
                    WHERE provider=? AND next_request_at<=clock_timestamp()
                    """), (1000 + requestsPerSecond - 1) / requestsPerSecond, provider) == 1;
        });
    }

    void cooldown(String provider, Duration delay) {
        jdbc.update(q("""
                UPDATE @history_request_budget SET next_request_at=greatest(next_request_at,
                    clock_timestamp()+?*interval '1 millisecond') WHERE provider=?
                """), delay.toMillis(), provider);
    }

    void retry(Claim claim, String failure, Duration delay, boolean undoAttempt) {
        jdbc.update(q("""
                UPDATE @history_window SET state='WAITING', fence=NULL, lease_until=NULL, failure=?,
                    available_at=clock_timestamp()+?*interval '1 millisecond', attempts=attempts-?
                WHERE id=? AND fence=? AND lease_until>clock_timestamp()
                """), failure, delay.toMillis(), undoAttempt ? 1 : 0, claim.id(), claim.fence());
    }

    boolean finish(Claim claim, Batch batch, Assessment assessed, Instant received, Instant deadline, String reason) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            Window window = claim.window();
            // Serializes competing refreshes and their revision/visibility ordering for this series and date.
            lock("series/" + window.provider() + "/" + window.basis() + "/" + window.interval()
                    + "/" + window.listing() + "/" + window.date());
            var fenced = jdbc.query(q("""
                    SELECT id FROM @history_window WHERE id=? AND fence=? AND lease_until>clock_timestamp() FOR UPDATE
                    """), (rs, i) -> rs.getObject(1, UUID.class), claim.id(), claim.fence());
            if (fenced.isEmpty()) return false;
            // Serialize the last active job cancellation with completion without blocking unrelated jobs.
            var owners = jdbc.query(q("""
                    SELECT j.id FROM @history_job j JOIN @history_job_window jw ON jw.job_id=j.id
                    WHERE jw.window_id=? AND j.cancelled_at IS NULL AND j.run_after<=clock_timestamp() ORDER BY j.id FOR UPDATE OF j
                    """), (rs, i) -> rs.getObject(1, UUID.class), claim.id());
            if (owners.isEmpty()) {
                retry(claim, "ALL_OWNERS_CANCELLED", Duration.ZERO, true);
                return false;
            }
            Instant current = databaseNow();
            boolean expired = !current.isBefore(deadline) || !received.isBefore(deadline);
            Disposition status = expired ? Disposition.RETENTION_EXPIRED : assessed.disposition();
            var coverage = expired ? new Coverage(window.slots().size(), 0, List.of(), List.of(), 0, 0, 0, "RIGHT_EXPIRED")
                    : new Coverage(window.slots().size(), assessed.accepted().size(), assessed.missing(),
                    assessed.conflicting(), assessed.duplicates(), assessed.rejected(), assessed.partial(), reason);
            Instant publication = batch == null ? null : batch.publishedThrough();
            if (publication != null && (!ReferenceFormat.instant(publication) || publication.isAfter(received))) {
                throw new IllegalArgumentException("Invalid source publication bound");
            }
            jdbc.update(q("""
                    INSERT INTO @history_result(window_id,disposition,coverage,acquired_at,published_through,retain_until,
                        generation,source_revision,response_sha256) VALUES (?,?,?::jsonb,?,?,?,?,?,?)
                    """), claim.id(), status.name(), json(coverage), sql(received), expired ? null : sql(publication),
                    sql(deadline), expired || batch == null ? null : batch.generation(),
                    expired || batch == null ? null : batch.sourceRevision(),
                    expired || batch == null ? null : batch.responseSha256());
            if (!expired && !assessed.accepted().isEmpty()) revisions(claim, assessed.accepted());
            jdbc.update(q("UPDATE @history_window SET state='DONE',fence=NULL,lease_until=NULL,failure=? WHERE id=?"),
                    reason, claim.id());
            return true;
        }));
    }

    private void revisions(Claim claim, List<Accepted> accepted) {
        var work = claim.window();
        var instrument = work.instrument();
        var heads = new HashMap<Instant, Head>();
        jdbc.query(q("""
                SELECT DISTINCT ON (bucket_from) bucket_from, bucket_to, id, reference_edition, calendar_sha256, candle
                FROM @history_revision WHERE provider=? AND basis=? AND candle_interval=? AND listing_id=? AND trade_date=?
                ORDER BY bucket_from,ordinal DESC
                """), rs -> {
            heads.put(time(rs, "bucket_from"),new Head(rs.getObject("id", UUID.class),
                    rs.getObject("reference_edition", UUID.class), rs.getString("calendar_sha256"),
                    time(rs, "bucket_to"), rs.getString("candle") == null ? null : decode(rs.getString("candle"), Candle.class)));
        }, work.provider(), work.basis().name(), work.interval().name(), work.listing(), work.date());
        var rows = new ArrayList<Object[]>();
        for (Accepted row : accepted) {
            var head = heads.get(row.slot().from());
            if (head != null && head.candle() != null && head.edition().equals(instrument.referenceEdition()) && head.calendar().equals(work.calendarSha256())
                    && head.end().equals(row.slot().to()) && head.candle().sourceTime().equals(row.candle().sourceTime())
                    && head.candle().values().numericallyEquals(row.candle().values())) continue;
            UUID id = UUID.nameUUIDFromBytes((claim.id() + "/" + row.slot().from()).getBytes(StandardCharsets.UTF_8));
            rows.add(new Object[]{id,head == null ? null : head.id(),claim.id(),instrument.referenceEdition(),
                    work.calendarSha256(),instrument.security(),work.listing(),work.provider(),work.basis().name(),
                    work.interval().name(),work.date(),sql(row.slot().from()),sql(row.slot().to()),json(row.candle())});
        }
        jdbc.batchUpdate(q("""
                INSERT INTO @history_revision(id,predecessor,result_id,reference_edition,calendar_sha256,security_id,
                    listing_id,provider,basis,candle_interval,trade_date,bucket_from,bucket_to,candle)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb)
                """), rows);
    }

    // Executed in a later transaction. A retry after an ambiguous result only witnesses committed data.
    int witness() {
        return tx.execute(ignored -> {
            lock("visibility");
            return jdbc.update(q("""
                    WITH pending AS (
                        SELECT window_id FROM @history_result WHERE witnessed_at IS NULL AND retain_until>clock_timestamp()
                            AND acquired_at<=clock_timestamp() ORDER BY acquired_at,window_id LIMIT 256
                    )
                    UPDATE @history_result r SET witnessed_at=clock_timestamp()
                    FROM pending WHERE r.window_id=pending.window_id AND r.witnessed_at IS NULL
                    """));
        });
    }

    List<Report> coverage(UUID job, Instant cut, UUID after, int limit) {
        return jdbc.query(q("""
                SELECT r.window_id, r.disposition, r.coverage, r.witnessed_at,
                       w.intent->>'date' AS day, w.intent->>'listing' AS listing, w.intent->>'interval' AS cadence
                FROM @history_job_window jw JOIN @history_result r ON r.window_id=jw.window_id
                    JOIN @history_window w ON r.window_id=w.id
                WHERE jw.job_id=? AND r.witnessed_at<? AND r.retain_until>clock_timestamp() AND w.id>?
                ORDER BY w.id LIMIT ?
                """), (rs, i) -> new Report(rs.getObject(1, UUID.class), LocalDate.parse(rs.getString("day")),
                rs.getString("listing") == null ? null : UUID.fromString(rs.getString("listing")),
                Interval.valueOf(rs.getString("cadence")), Disposition.valueOf(rs.getString("disposition")),
                time(rs, "witnessed_at"), decode(rs.getString("coverage"), Coverage.class)),
                job, sql(cut), after == null ? UUID.fromString("00000000-0000-0000-0000-000000000000") : after, limit);
    }

    List<Revision> read(String provider, Basis basis, Interval interval, UUID listing, LocalDate from,
                        LocalDate to, Instant cut, int limit) {
        return readTx.execute(ignored -> jdbc.query(q("""
                SELECT latest.* FROM (
                    SELECT DISTINCT ON (v.bucket_from) v.*,r.published_through,r.acquired_at,r.witnessed_at,
                        r.retain_until,r.source_revision,r.response_sha256,r.generation,w.intent->'instrument' AS instrument
                    FROM @history_revision v JOIN @history_result r ON v.result_id=r.window_id
                       JOIN @history_window w ON r.window_id=w.id
                    WHERE v.provider=? AND v.basis=? AND v.candle_interval=? AND v.listing_id=?
                      AND v.trade_date>=? AND v.trade_date<? AND v.bucket_to<=?
                      AND r.witnessed_at<? AND (r.published_through IS NULL OR r.published_through<?)
                    ORDER BY v.bucket_from,v.ordinal DESC
                ) latest WHERE retain_until>clock_timestamp() ORDER BY bucket_from LIMIT ?
                """), (rs, i) -> new Revision(rs.getObject("id", UUID.class), rs.getObject("predecessor", UUID.class),
                rs.getObject("security_id", UUID.class), rs.getObject("listing_id", UUID.class),
                rs.getObject("reference_edition", UUID.class), rs.getString("calendar_sha256"), rs.getString("provider"),
                Basis.valueOf(rs.getString("basis")), Interval.valueOf(rs.getString("candle_interval")),
                rs.getObject("trade_date", LocalDate.class),time(rs,"bucket_from"),time(rs,"bucket_to"),
                decode(rs.getString("candle"),Candle.class),time(rs,"published_through"),time(rs,"acquired_at"),
                time(rs,"witnessed_at"),rs.getString("source_revision"),rs.getString("response_sha256"),
                rs.getObject("generation", Long.class),decode(rs.getString("instrument"),Instrument.class)), provider,basis.name(),interval.name(),listing,from,to,
                sql(cut),sql(cut),sql(cut),limit));
    }

    int purgeExpired(int limit) {
        return jdbc.update(q("""
                WITH expired AS (
                    SELECT v.ordinal FROM @history_revision v JOIN @history_result r ON v.result_id=r.window_id
                    WHERE r.retain_until<=clock_timestamp() AND v.candle IS NOT NULL ORDER BY r.retain_until,v.ordinal
                    LIMIT ? FOR UPDATE OF v SKIP LOCKED
                )
                UPDATE @history_revision v SET candle=NULL FROM expired WHERE v.ordinal=expired.ordinal
                """),limit);
    }

    Instant databaseNow() {
        return jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    private void lock(String identifier) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> {}, schema + "/history/" + identifier);
    }

    private String q(String sql) { return sql.replace("@", schema + "."); }
    static OffsetDateTime sql(Instant value) { return value == null ? null : value.atOffset(ZoneOffset.UTC); }
    private static Instant time(ResultSet row, String field) throws SQLException {
        var value = row.getObject(field, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
    private static final tools.jackson.databind.json.JsonMapper JSON = ReferenceFormat.mapper();

    private static String json(Object value) { return JSON.writeValueAsString(value); }
    private static <T> T decode(String value, Class<T> type) { return JSON.readValue(value,type); }
    private static String digest(String value) { return MarketNormalizer.digest(value.getBytes(StandardCharsets.UTF_8)); }
}
