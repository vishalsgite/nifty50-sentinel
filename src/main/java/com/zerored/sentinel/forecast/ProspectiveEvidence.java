package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.market.MarketCalendar.Window;
import com.zerored.sentinel.market.MarketData.Observation;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.reference.ReferenceQuery.Response;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

/** Exact source heads under the synthetic serving policy. All clocks come from the journal. */
final class ProspectiveEvidence {
    record Cash(Observation observation, Instant known) {
        BigDecimal price() { return BigDecimal.valueOf(observation.quote().lastPricePaise(),2); }
        Instant observed() { return observation.quote().exchangeAt(); }
    }
    record Index(UUID id, BigDecimal price, Instant observed, Instant received, Instant known, Instant expiry) {}
    record Key(UUID security,Instant time) {}

    private final JdbcTemplate jdbc;
    private final String schema;
    private final ObjectMapper json;

    ProspectiveEvidence(JdbcTemplate jdbc, String schema, ObjectMapper json) {
        this.jdbc=jdbc;
        this.schema=schema;
        this.json=json;
    }

    Map<Key,Cash> cash(Response<?> ref, Window session, Instant t) {
        var result=new HashMap<Key,Cash>();
        jdbc.query("""
                SELECT selected.* FROM (
                  SELECT DISTINCT ON (o.security_id,o.exchange_at) o.id,o.body,o.exchange_at,o.received_at,o.retain_until,x.durable_seen_at
                  FROM %1$s.market_observation o JOIN %1$s.market_outbox x ON x.id=o.id AND x.received_at=o.received_at
                  WHERE o.scope='SYNTHETIC' AND o.reference_edition=? AND o.exchange_at>=? AND o.exchange_at<?
                    AND (o.exchange_at=? OR mod(extract(epoch FROM o.exchange_at)::bigint,60)=58)
                    AND x.durable_seen_at<? AND o.retain_until>clock_timestamp()
                  ORDER BY o.security_id,o.exchange_at,o.received_at DESC,x.sequence DESC LIMIT 4601
                ) selected
                WHERE NOT EXISTS (SELECT 1 FROM %1$s.analytical_source_withdrawal w WHERE w.source_kind='MARKET'
                      AND w.source_id=selected.id AND w.available_at<clock_timestamp())
                """.formatted(schema),rs -> {
            var row=json.readValue(rs.getString("body"),Observation.class);
            var known=time(rs,"durable_seen_at");
            var point=new Cash(row,known);
            if (!valid(point,ref,session,t)) return;
            result.put(new Key(row.instrument().securityId(),point.observed()),point);
        },ref.provenance().editionId(),sql(session.from()),sql(t),sql(session.from()),sql(t));
        ForecastCatalog.require(result.size()<4601);
        return result;
    }

    Map<Instant,Index> benchmark(String source, UUID authority, String index, String calendar, Instant from, Instant t) {
        var result=new HashMap<Instant,Index>();
        jdbc.query("""
                SELECT h.* FROM (
                  SELECT DISTINCT ON (market_at) * FROM %s.technical_benchmark_observation
                  WHERE source=? AND authority=? AND index_id=? AND calendar_sha256=? AND candle_interval='MINUTE'
                     AND market_at>=? AND market_at<? AND witnessed_at<?
                     AND mod(extract(epoch FROM market_at)::bigint,60)=58
                  ORDER BY market_at,revision DESC LIMIT 8
                ) h WHERE h.index_points IS NOT NULL AND h.retain_until>clock_timestamp()
                """.formatted(schema),rs -> {
            var point=new Index(rs.getObject("id",UUID.class),rs.getBigDecimal("index_points"),time(rs,"market_at"),
                    time(rs,"received_at"),time(rs,"witnessed_at"),time(rs,"retain_until"));
            result.put(point.observed(),point);
        },source,authority,index,calendar,sql(from),sql(t),sql(t));
        return result;
    }

    boolean identities(Member m,Cash sample) {
        var b=sample.observation().instrument();
        return m.primaryListing().id().equals(b.listingId()) && m.securityId().equals(b.securityId())
                && m.issuerId().equals(b.issuerId()) && m.companyId().equals(b.companyId())
                && m.isin().equals(b.isin()) && m.sectorId().equals(b.sectorId());
    }

    void trace(ObjectNode n,Cash point) {
        var row=point.observation();
        n.put("revision",row.id().toString()).put("source",micros(point.observed())).put("exchange",micros(point.observed()))
                .put("received",micros(row.receivedAt())).put("known",micros(point.known()))
                .put("published",micros(point.known())).put("expires",micros(row.retainUntil()))
                .put("rights",row.rightsId());
    }

    void trace(ObjectNode n,Index point) {
        n.put("source",micros(point.observed())).put("exchange",micros(point.observed()))
                .put("received",micros(point.received())).put("known",micros(point.known()))
                .put("published",micros(point.known())).put("expires",micros(point.expiry()));
    }

    private static boolean valid(Cash point, Response<?> ref, Window session, Instant t) {
        var row=point.observation();
        var q=row.quote();
        var calendar=ref.membership().calendar();
        return row.scope()==com.zerored.sentinel.reference.ReferenceData.Scope.SYNTHETIC
                && ref.provenance().sha256().equals(row.referenceSha256()) && ref.indexId().equals(row.indexId())
                && session.from().equals(row.session().from()) && session.to().equals(row.session().to())
                && row.session().continuous() && calendar.id().equals(row.session().calendarId())
                && calendar.version().equals(row.session().calendarVersion()) && calendar.evidence().equals(row.session().evidence())
                && q.lastPricePaise()!=null && q.lastPricePaise()>0 && point.observed().equals(q.lastTradeAt())
                && !row.receivedAt().isBefore(point.observed()) && !point.known().isBefore(row.receivedAt()) && point.known().isBefore(t)
                && row.rightsId()!=null && row.retainUntil().isAfter(t);
    }

    static Instant time(java.sql.ResultSet rs,String col) throws java.sql.SQLException {
        return rs.getObject(col,OffsetDateTime.class).toInstant();
    }

    static long micros(Instant at) {
        return Math.addExact(Math.multiplyExact(at.getEpochSecond(),1_000_000),at.getNano()/1000);
    }

    static Instant fromMicros(long at) {
        return Instant.ofEpochSecond(Math.floorDiv(at,1_000_000),Math.floorMod(at,1_000_000)*1000);
    }
}
