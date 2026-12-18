package com.zerored.sentinel.market.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static com.zerored.sentinel.market.MarketData.*;

@Repository
@DependsOnDatabaseInitialization
public class MarketJournal {
    public record Position(long sequence, UUID id, UUID key, Instant receivedAt, Instant retainUntil,
                           Instant durableSeenAt, Observation observation) {}
    public record Ack(UUID id, String topic, int partition, long offset) {}
    public record Backlog(long waiting, long acknowledged, long terminal) {}

    private record Owner(UUID id, long process, long transport, long generation, long revision, UUID session,
                         Instant until, Instant now) {
        boolean owns(Lease lease) { return lease.owner().equals(id) && process == lease.processEpoch(); }
        boolean permits(Stream stream, Instant received) {
            return owns(stream.lease()) && transport == stream.epoch() && generation == stream.generation()
                    && stream.sessionId().equals(session) && until != null && now.isBefore(until)
                    && received.isBefore(until);
        }
    }
    private record Tail(long generation, UUID session, UUID edition, String fingerprint, Instant received, UUID id) {}
    private record Registered(Disposition state, UUID observation, Reason reason) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String p;
    private final SentinelSettings.Storage storage;
    private final JsonMapper json = ReferenceFormat.mapper();

    public MarketJournal(JdbcTemplate jdbc, PlatformTransactionManager manager, SentinelSettings settings) {
        this.jdbc = jdbc;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(4);
        storage = settings.storage();
        p = storage.schema() + ".";
    }

    public void verifyDeploymentDatabase(String role) {
        var matches = jdbc.queryForObject("""
                SELECT current_database()=? AND current_user=? AND NOT pg_is_in_recovery()
                   AND current_setting('transaction_read_only')='off' AND current_setting('synchronous_commit')='on'
                   AND current_setting('fsync')='on' AND current_setting('full_page_writes')='on'
                   AND has_schema_privilege(current_user,?,'USAGE')
                """, Boolean.class, storage.database(), role, storage.schema());
        if (!Boolean.TRUE.equals(matches)) throw new IllegalStateException("Sentinel database durability or role check failed");
        if (jdbc.queryForObject("SELECT count(*) FROM " + p
                + "flyway_schema_history WHERE version IN ('1','2','3','4') AND success", Integer.class) != 4) {
            throw new IllegalStateException("Sentinel market migrations are incomplete");
        }
        for (var table : List.of("market_owner", "market_tail", "market_outbox", "market_receipt", "market_observation",
                "market_gap")) {
            var writable = jdbc.queryForObject("""
                    SELECT relpersistence='p' AND has_table_privilege(current_user,oid,'SELECT')
                       AND has_table_privilege(current_user,oid,'INSERT')
                       AND (NOT ? OR has_table_privilege(current_user,oid,'UPDATE'))
                    FROM pg_class WHERE oid=to_regclass(?)
                    """, Boolean.class, List.of("market_owner","market_tail","market_outbox").contains(table), p + table);
            if (!Boolean.TRUE.equals(writable)) throw new IllegalStateException("Sentinel journal permissions or persistence failed");
        }
        for (var sequence : List.of("market_outbox_sequence_seq", "market_gap_id_seq")) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT has_sequence_privilege(current_user,?,'USAGE')",
                    Boolean.class, p + sequence))) {
                throw new IllegalStateException("Sentinel journal sequence permissions failed");
            }
        }
    }

    public Lease claim(Scope scope, UUID process) {
        return tx.execute(ignored -> {
            jdbc.update("INSERT INTO " + p + "market_owner(scope) VALUES (?) ON CONFLICT DO NOTHING", scope.name());
            Owner before = owner(scope, " FOR UPDATE");
            if (process.equals(before.id())) return new Lease(scope, process, before.process());
            if (before.id() != null) return null;
            long epoch = Objects.requireNonNull(jdbc.queryForObject("UPDATE " + p + """
                    market_owner SET owner_id=?,process_epoch=process_epoch+1,authorized_until=NULL WHERE scope=?
                    RETURNING process_epoch
                    """, Long.class, process, scope.name()));
            return new Lease(scope, process, epoch);
        });
    }

    public Stream open(Lease lease, long generation, long revision, UUID session, Instant until) {
        return tx.execute(ignored -> {
            Owner before = owner(lease.scope(), " FOR UPDATE");
            if (!before.owns(lease) || !eligible(before, generation, revision, session, until)) return null;
            long epoch = Objects.requireNonNull(jdbc.queryForObject("UPDATE " + p + """
                    market_owner SET transport_epoch=transport_epoch+1,generation=?,revision=?,session_id=?,authorized_until=?
                    WHERE scope=? RETURNING transport_epoch
                    """, Long.class, generation, revision, session, sql(until), lease.scope().name()));
            return new Stream(lease, epoch, generation, session);
        });
    }

    public boolean renew(Stream stream, long revision, Instant until) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            var lease = stream.lease();
            Owner before = owner(lease.scope(), " FOR UPDATE");
            if (!before.owns(lease) || before.transport() != stream.epoch() || before.until() == null
                    || !eligible(before, stream.generation(), revision, stream.sessionId(), until)) return false;
            return jdbc.update("UPDATE " + p + "market_owner SET authorized_until=?,revision=? WHERE scope=?",
                    sql(until), revision, lease.scope().name()) == 1;
        }));
    }

    private static boolean eligible(Owner before, long generation, long revision, UUID session, Instant until) {
        return session != null && generation > 0 && revision >= before.revision() && generation >= before.generation()
                && (generation != before.generation() || before.session() == null || session.equals(before.session()))
                && before.now().isBefore(until);
    }

    public boolean releaseUnstarted(Scope scope, UUID process) {
        return jdbc.update("UPDATE " + p + """
                market_owner SET owner_id=NULL WHERE scope=? AND owner_id=? AND authorized_until IS NULL
                """, scope.name(), process) == 1;
    }

    public int pendingWithin(Scope scope, int limit) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM (SELECT 1 FROM " + p + """
                market_outbox WHERE scope=? AND acknowledged_at IS NULL AND terminal_reason IS NULL LIMIT ?) AS bounded
                """, Integer.class, scope.name(), (long) limit + 1));
    }

    public void disarm(Stream stream) {
        var lease = stream.lease();
        jdbc.update("UPDATE " + p + """
                market_owner SET authorized_until=NULL WHERE scope=? AND owner_id=? AND process_epoch=?
                AND transport_epoch=?
                """, lease.scope().name(), lease.owner(), lease.processEpoch(), stream.epoch());
    }

    /** Only for an ambiguous SQL open when the serialized owner has not attempted that socket. */
    public void disarmUnopened(Lease lease) {
        jdbc.update("UPDATE " + p + """
                market_owner SET authorized_until=NULL WHERE scope=? AND owner_id=? AND process_epoch=?
                """, lease.scope().name(), lease.owner(), lease.processEpoch());
    }

    public boolean release(Lease lease) {
        return jdbc.update("UPDATE " + p + """
                market_owner SET owner_id=NULL,authorized_until=NULL WHERE scope=? AND owner_id=? AND process_epoch=?
                AND authorized_until IS NULL
                """, lease.scope().name(), lease.owner(), lease.processEpoch()) == 1;
    }

    /** Operator repair compares the exact stale owner and is authorized only after external fencing and BSS resolution. */
    public boolean fence(Lease expected) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            Owner before = owner(expected.scope(), " FOR UPDATE");
            if (!before.owns(expected)) return false;
            jdbc.update("UPDATE " + p + "market_owner SET owner_id=NULL,authorized_until=NULL WHERE scope=?",
                    expected.scope().name());
            insertGap(expected, before.transport(), Reason.TRANSPORT_GAP, null);
            return true;
        }));
    }

    public boolean owns(Lease lease) { return owner(lease.scope(), "").owns(lease); }

    public void gap(Lease lease, Long transport, Reason reason, Long minimumFrames) {
        tx.executeWithoutResult(ignored -> {
            if (owner(lease.scope(), " FOR SHARE").owns(lease)) insertGap(lease, transport, reason, minimumFrames);
        });
    }

    private void insertGap(Lease lease, Long transport, Reason reason, Long minimumFrames) {
        jdbc.update("INSERT INTO " + p + """
                market_gap(scope,process_epoch,transport_epoch,noticed_at,reason,minimum_frames)
                VALUES (?,?,?,clock_timestamp(),?,?)
                """, lease.scope().name(), lease.processEpoch(), transport, reason.name(), minimumFrames);
    }

    public List<Result> admit(Lease lease, List<Receipt> input, Duration duplicateWindow) {
        if (input.isEmpty()) return List.of();
        return Objects.requireNonNull(tx.execute(ignored -> {
            Owner owner = owner(lease.scope(), " FOR UPDATE");
            if (!owner.owns(lease)) return input.stream().map(r -> fenced(r)).toList();

            Map<UUID, Registered> existing = receipts(input);
            var tails = tails(lease.scope(), input);
            var changedTails = new HashMap<UUID, Tail>();
            var result = new ArrayList<Result>(input.size());
            var fresh = new ArrayList<Result>(input.size());
            for (var row : input) {
                var found = existing.get(row.id());
                Result outcome;
                if (found != null) {
                    outcome = new Result(row, found.state(), found.observation(), found.reason());
                } else if (!row.delivery().stream().lease().equals(lease)) {
                    outcome = fenced(row);
                } else if (row.reason() != null) {
                    outcome = new Result(row, Disposition.REJECTED, null, row.reason());
                } else if (!owner.permits(row.delivery().stream(), row.receivedAt())) {
                    outcome = fenced(row);
                } else {
                    Observation quote = row.observation();
                    UUID security = quote.instrument().securityId();
                    Tail previous = tails.get(security);
                    outcome = classify(row, previous, duplicateWindow);
                    if (outcome.disposition() == Disposition.ACCEPTED) {
                        Stream stream = row.delivery().stream();
                        var tail = new Tail(stream.generation(), stream.sessionId(), quote.referenceEdition(),
                                quote.fingerprint(), row.receivedAt(), row.id());
                        tails.put(security, tail);
                        changedTails.put(security, tail);
                    }
                }
                if (found == null && row.delivery().stream().lease().equals(lease)) {
                    existing.put(row.id(), new Registered(outcome.disposition(), outcome.observationId(), outcome.reason()));
                    fresh.add(outcome);
                }
                result.add(outcome);
            }
            // Persist only newly enumerated IDs. An ambiguous transaction acknowledgement can safely replay the batch.
            write(lease, fresh, changedTails);
            return List.copyOf(result);
        }));
    }

    private static Result fenced(Receipt receipt) {
        return new Result(receipt, Disposition.REJECTED, null, Reason.FENCED);
    }

    private static Result classify(Receipt receipt, Tail previous, Duration duplicateWindow) {
        var quote = receipt.observation();
        var stream = receipt.delivery().stream();
        if (previous != null && stream.generation() == previous.generation()
                && stream.sessionId().equals(previous.session()) && quote.referenceEdition().equals(previous.edition())
                && quote.fingerprint().equals(previous.fingerprint())
                && !receipt.receivedAt().isBefore(previous.received())
                && !receipt.receivedAt().isAfter(previous.received().plus(duplicateWindow))) {
            return new Result(receipt, Disposition.DUPLICATE, previous.id(), Reason.ADJACENT_SNAPSHOT);
        }
        return new Result(receipt, Disposition.ACCEPTED, receipt.id(), null);
    }

    private Map<UUID, Registered> receipts(List<Receipt> inputs) {
        var ids = inputs.stream().map(Receipt::id).distinct().toArray(UUID[]::new);
        var rows = new HashMap<UUID, Registered>();
        jdbc.query("SELECT id,disposition,observation_id,reason FROM " + p + "market_receipt WHERE id IN ("
                + marks(ids.length) + ")", rs -> {
                    String reason = rs.getString("reason");
                    rows.put(rs.getObject("id", UUID.class), new Registered(Disposition.valueOf(rs.getString("disposition")),
                            rs.getObject("observation_id", UUID.class), reason == null ? null : Reason.valueOf(reason)));
                }, (Object[]) ids);
        return rows;
    }

    private Map<UUID, Tail> tails(Scope scope, List<Receipt> inputs) {
        var args = new ArrayList<>();
        args.add(scope.name());
        inputs.stream().filter(i -> i.observation() != null).map(i -> i.observation().instrument().securityId())
                .distinct().forEach(args::add);
        var rows = new HashMap<UUID, Tail>();
        if (args.size() == 1) return rows;
        jdbc.query("SELECT * FROM " + p + "market_tail WHERE scope=? AND security_id IN (" + marks(args.size() - 1)
                + ")", rs -> {
                    rows.put(rs.getObject("security_id", UUID.class), new Tail(rs.getLong("generation"),
                            rs.getObject("session_id", UUID.class), rs.getObject("edition_id", UUID.class),
                            rs.getString("fingerprint"), time(rs, "last_received"), rs.getObject("observation_id", UUID.class)));
                }, args.toArray());
        return rows;
    }

    private void write(Lease lease, List<Result> fresh, Map<UUID, Tail> tails) {
        var accepted = fresh.stream().filter(result -> result.disposition() == Disposition.ACCEPTED)
                .map(result -> result.receipt().observation()).toList();
        jdbc.batchUpdate("INSERT INTO " + p + """
                market_receipt(id,scope,owner_id,process_epoch,transport_epoch,frame_seq,packet_no,received_at,
                disposition,observation_id,reason) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, fresh.stream().map(r -> {
                    var row = r.receipt();
                    var pos = row.delivery();
                    return new Object[]{row.id(), lease.scope().name(), lease.owner(), lease.processEpoch(), pos.stream().epoch(),
                            pos.frame(), pos.packet(), sql(row.receivedAt()), r.disposition().name(), r.observationId(),
                            r.reason() == null ? null : r.reason().name()};
                }).toList());
        if (accepted.isEmpty()) return;
        jdbc.batchUpdate("INSERT INTO " + p + """
                market_observation(received_at,id,scope,security_id,exchange_at,last_trade_at,reference_edition,retain_until,body)
                VALUES (?,?,?,?,?,?,?,?,?::jsonb)
                """, accepted.stream().map(o -> new Object[]{sql(o.receivedAt()), o.id(), o.scope().name(),
                o.instrument().securityId(), sql(o.quote().exchangeAt()), sql(o.quote().lastTradeAt()),
                o.referenceEdition(), sql(o.retainUntil()), json.writeValueAsString(o)}).toList());
        jdbc.batchUpdate("INSERT INTO " + p + """
                market_outbox(id,received_at,scope,key) VALUES (?,?,?,?)
                """, accepted.stream().map(o -> new Object[]{o.id(), sql(o.receivedAt()), o.scope().name(),
                o.instrument().securityId()}).toList());
        jdbc.batchUpdate("INSERT INTO " + p + """
                market_tail(scope,security_id,generation,session_id,edition_id,fingerprint,last_received,observation_id)
                VALUES (?,?,?,?,?,?,?,?) ON CONFLICT (scope,security_id) DO UPDATE SET generation=EXCLUDED.generation,
                session_id=EXCLUDED.session_id,edition_id=EXCLUDED.edition_id,fingerprint=EXCLUDED.fingerprint,
                last_received=EXCLUDED.last_received,observation_id=EXCLUDED.observation_id
                """, tails.entrySet().stream().map(e -> {
                    var t = e.getValue();
                    return new Object[]{lease.scope().name(), e.getKey(), t.generation(), t.session(), t.edition(), t.fingerprint(),
                            sql(t.received()), t.id()};
                }).toList());
    }

    public List<Position> pending(Lease lease, int limit) {
        return Objects.requireNonNull(tx.execute(ignored -> {
            if (!owner(lease.scope(), " FOR SHARE").owns(lease)) return List.of();
            // The statement sees only committed journal rows. Persist the first observed visibility before publishing.
            return jdbc.query("""
                    WITH chosen AS (
                        SELECT sequence FROM %1$smarket_outbox
                        WHERE scope=? AND acknowledged_at IS NULL AND terminal_reason IS NULL
                        ORDER BY sequence LIMIT ?
                    ), seen AS (
                        UPDATE %1$smarket_outbox x SET durable_seen_at=COALESCE(x.durable_seen_at,clock_timestamp())
                        FROM chosen c WHERE x.sequence=c.sequence
                        RETURNING x.sequence,x.id,x.key,x.received_at,x.durable_seen_at
                    )
                    SELECT s.*,o.body,o.retain_until FROM seen s JOIN %1$smarket_observation o
                      ON (o.received_at,o.id)=(s.received_at,s.id) ORDER BY s.sequence
                    """.formatted(p), (rs,i) -> new Position(rs.getLong("sequence"), rs.getObject("id",UUID.class),
                    rs.getObject("key",UUID.class), time(rs,"received_at"), time(rs,"retain_until"),
                    time(rs,"durable_seen_at"), json.readValue(rs.getString("body"),Observation.class)),
                    lease.scope().name(), limit);
        }));
    }

    public boolean acknowledge(Lease lease, List<Ack> acknowledgements, Instant at) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            if (!owner(lease.scope(), " FOR SHARE").owns(lease)) return false;
            jdbc.batchUpdate("UPDATE " + p + """
                    market_outbox SET acknowledged_at=?,topic=?,partition_id=?,broker_offset=? WHERE id=? AND scope=?
                    AND terminal_reason IS NULL AND acknowledged_at IS NULL
                    """, acknowledgements.stream().map(a -> new Object[]{sql(at),a.topic(),a.partition(),a.offset(),
                    a.id(),lease.scope().name()}).toList());
            return true;
        }));
    }

    public boolean terminal(Lease lease, UUID id, Reason reason) {
        return Boolean.TRUE.equals(tx.execute(ignored -> owner(lease.scope(), " FOR SHARE").owns(lease)
                && jdbc.update("UPDATE " + p + """
                    market_outbox SET terminal_reason=? WHERE id=? AND scope=? AND acknowledged_at IS NULL
                    """, reason.name(), id, lease.scope().name()) == 1));
    }

    /** Re-enqueue named, still-retained obligations after verified loss. IDs and first durable visibility stay stable. */
    public int requeue(Lease lease, List<UUID> identities, Instant at) {
        if (identities.isEmpty() || identities.size() > 512) throw new IllegalArgumentException("Bounded replay IDs required");
        return Objects.requireNonNull(tx.execute(ignored -> {
            if (!owner(lease.scope()," FOR SHARE").owns(lease)) return 0;
            var args = new ArrayList<Object>();
            args.add(lease.scope().name());
            args.add(sql(at));
            args.addAll(identities);
            return jdbc.update("""
                    UPDATE %1$smarket_outbox x
                    SET acknowledged_at=NULL,topic=NULL,partition_id=NULL,broker_offset=NULL,replay_count=replay_count+1
                    FROM %1$smarket_observation o
                    WHERE (o.received_at,o.id)=(x.received_at,x.id) AND x.scope=? AND o.retain_until>?
                      AND x.id IN (%2$s) AND x.acknowledged_at IS NOT NULL AND x.terminal_reason IS NULL
                    """.formatted(p, marks(identities.size())), args.toArray());
        }));
    }

    public Backlog backlog(Scope scope) {
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE acknowledged_at IS NULL AND terminal_reason IS NULL), "
                + "count(acknowledged_at), count(terminal_reason) FROM " + p + "market_outbox WHERE scope=?",
                (rs,i) -> new Backlog(rs.getLong(1),rs.getLong(2),rs.getLong(3)), scope.name());
    }

    private Owner owner(Scope scope, String lock) {
        var rows = jdbc.query("SELECT *,clock_timestamp() AS read_clock FROM " + p + "market_owner WHERE scope=?" + lock,
                (rs,i) -> new Owner(rs.getObject("owner_id",UUID.class),rs.getLong("process_epoch"),
                        rs.getLong("transport_epoch"),rs.getLong("generation"),rs.getLong("revision"),
                        rs.getObject("session_id",UUID.class),time(rs,"authorized_until"),time(rs,"read_clock")),scope.name());
        return rows.isEmpty() ? new Owner(null,0,0,0,-1,null,null,Instant.EPOCH) : rows.getFirst();
    }

    private static OffsetDateTime sql(Instant t) { return t == null ? null : t.atOffset(ZoneOffset.UTC); }
    private static Instant time(ResultSet r, String c) throws SQLException {
        OffsetDateTime t = r.getObject(c, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
    private static String marks(int size) { return String.join(",", Collections.nCopies(size,"?")); }
}
