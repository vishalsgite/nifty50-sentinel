package com.zerored.sentinel.market.store;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.CandleMath;
import com.zerored.sentinel.market.CandleMath.Bucket;
import com.zerored.sentinel.market.CandleMath.Candle;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static com.zerored.sentinel.market.MarketData.Observation;

@Repository
@DependsOnDatabaseInitialization
public class CandleRevisions {
    public record Revision(long number, Long predecessor, Instant cut, Instant recordedAt, String checksum, Candle candle) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json = ReferenceFormat.mapper();
    private final String prefix;

    public CandleRevisions(JdbcTemplate jdbc, PlatformTransactionManager manager, SentinelSettings settings) {
        this.jdbc = jdbc;
        this.prefix = settings.storage().schema() + ".";
        tx = new TransactionTemplate(manager);
        tx.setTimeout(10);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** Rebuild each enclosing bucket directly from the same causally observed journal cut. */
    public List<Revision> rebuild(Observation changed, Set<Integer> periods, Instant cut, int maximumSnapshots) {
        if (periods.isEmpty() || !Set.of(1,5,15).containsAll(periods) || maximumSnapshots < 1
                || maximumSnapshots > 200_000 || !ReferenceFormat.instant(cut) || !cut.isBefore(changed.retainUntil())) {
            throw new IllegalArgumentException("Invalid candle reconstruction parameters");
        }
        if (!changed.session().continuous() || changed.quote().exchangeAt() == null) return List.of();
        return tx.execute(ignored -> {
            OffsetDateTime now = jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class);
            if (now == null || cut.isAfter(now.toInstant())) throw new IllegalArgumentException("Future candle knowledge cut");
            var revisions = new ArrayList<Revision>();
            for (int minutes : periods.stream().sorted().toList()) {
                var bucket = CandleMath.bucket(changed.session(),changed.quote().exchangeAt(),minutes);
                String key = prefix + changed.scope() + "/" + changed.instrument().securityId() + "/" + minutes + "/" + bucket.from();
                jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> {}, key);
                var previous = history(changed.scope(), changed.instrument().securityId(), bucket, 1);
                var head = previous.isEmpty() ? null : previous.getFirst();
                if (head != null && !cut.isAfter(head.cut())) continue;
                var rows = input(changed,bucket,cut,now.toInstant(),maximumSnapshots);
                var bar = CandleMath.reconstruct(bucket,changed.session(),rows,cut);
                if (bar == null) continue;
                byte[] body = json.writeValueAsBytes(bar);
                String checksum = MarketNormalizer.digest(body);
                if (head != null && head.checksum().equals(checksum)) continue;

                Long predecessor = head == null ? null : head.number();
                long number = predecessor == null ? 1 : predecessor+1;
                var recorded = jdbc.queryForObject("INSERT INTO " + prefix + """
                        market_candle_revision(scope,security_id,minutes,bucket_from,revision,predecessor,source_cut,evidence_sha256,body)
                        VALUES (?,?,?,?,?,?,?,?,?::jsonb) RETURNING recorded_at
                        """,OffsetDateTime.class,changed.scope().name(),changed.instrument().securityId(),minutes,
                        sql(bucket.from()),number,predecessor,sql(cut),checksum,bodyAsString(body));
                revisions.add(new Revision(number,predecessor,cut,recorded.toInstant(),checksum,bar));
            }
            return List.copyOf(revisions);
        });
    }

    public List<Revision> history(Scope scope, UUID security, Bucket bucket, int limit) {
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Invalid candle history limit");
        return jdbc.query("SELECT * FROM " + prefix + """
                market_candle_revision WHERE scope=? AND security_id=? AND minutes=? AND bucket_from=?
                ORDER BY revision DESC LIMIT ?
                """, (rs,i) -> new Revision(rs.getLong("revision"),rs.getObject("predecessor",Long.class),
                rs.getObject("source_cut",OffsetDateTime.class).toInstant(),
                rs.getObject("recorded_at",OffsetDateTime.class).toInstant(),rs.getString("evidence_sha256"),
                json.readValue(rs.getString("body"),Candle.class)),scope.name(),security,bucket.minutes(),sql(bucket.from()),limit);
    }

    public Revision latestBefore(Scope scope, UUID security, Bucket bucket, Instant knownBefore) {
        if (!ReferenceFormat.instant(knownBefore)) throw new IllegalArgumentException("Invalid candle comparison cut");
        return jdbc.query("SELECT * FROM " + prefix + """
                market_candle_revision WHERE scope=? AND security_id=? AND minutes=? AND bucket_from=?
                  AND source_cut<? AND recorded_at<? ORDER BY revision DESC LIMIT 1
                """, (rs,i) -> new Revision(rs.getLong("revision"),rs.getObject("predecessor",Long.class),
                rs.getObject("source_cut",OffsetDateTime.class).toInstant(),
                rs.getObject("recorded_at",OffsetDateTime.class).toInstant(),rs.getString("evidence_sha256"),
                json.readValue(rs.getString("body"),Candle.class)),scope.name(),security,bucket.minutes(),sql(bucket.from()),
                sql(knownBefore),sql(knownBefore)).stream().findFirst().orElse(null);
    }

    public Observation witnessedObservation(UUID id) {
        return jdbc.query("""
                SELECT o.body FROM %1$smarket_outbox x JOIN %1$smarket_observation o
                    ON o.id=x.id AND o.received_at=x.received_at
                WHERE x.id=? AND x.scope='SYNTHETIC' AND x.durable_seen_at IS NOT NULL
                    AND o.retain_until>clock_timestamp()
                """.formatted(prefix),(rs,i)->json.readValue(rs.getString(1),Observation.class),id)
                .stream().findFirst().orElseThrow(() -> new IllegalArgumentException("Synthetic observation unavailable"));
    }

    private List<Observation> input(Observation changed, Bucket bucket, Instant cut, Instant now, int cap) {
        var rows = jdbc.query("""
                SELECT o.body FROM %1$smarket_observation o JOIN %1$smarket_outbox x ON x.id=o.id
                WHERE o.scope=? AND o.security_id=? AND o.exchange_at>=? AND o.exchange_at<?
                  AND x.durable_seen_at<? AND o.retain_until>?
                  AND NOT EXISTS (SELECT 1 FROM %1$sanalytical_source_withdrawal w
                    WHERE w.source_kind='MARKET' AND w.source_id=o.id AND w.available_at<?)
                LIMIT ?
                """.formatted(prefix),(rs,i) -> json.readValue(rs.getString(1),Observation.class),changed.scope().name(),
                changed.instrument().securityId(),sql(bucket.from()),sql(bucket.to()),sql(cut),sql(now),sql(cut),cap+1);
        if (rows.size() > cap) throw new IllegalStateException("Candle reconstruction snapshot limit exceeded");
        return rows;
    }

    private static OffsetDateTime sql(Instant t) { return t.atOffset(ZoneOffset.UTC); }
    private static String bodyAsString(byte[] value) { return new String(value,java.nio.charset.StandardCharsets.UTF_8); }
}
