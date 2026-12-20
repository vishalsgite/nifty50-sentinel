package com.zerored.sentinel.forecast;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.zerored.sentinel.forecast.ForecastCatalog.field;
import static com.zerored.sentinel.forecast.ForecastCatalog.require;

/** Independent consumer custody in an isolated reference database. */
final class LaneReferenceJournal {
    private final Connection db;
    private final ObjectMapper json;
    private final String entries;
    private final String rejects;
    private final String recipient;

    LaneReferenceJournal(Connection db,ObjectMapper json,String schema,String recipient) throws SQLException {
        require(schema.matches("lane_ref(?:_[a-z]+)?"));
        this.db=db;
        this.json=json;
        this.recipient=recipient;
        entries=schema+".entry";
        rejects=schema+".rejection";
        try (var command=db.createStatement()) {
            command.execute("CREATE SCHEMA IF NOT EXISTS "+schema);
            command.execute("""
                    CREATE TABLE IF NOT EXISTS %s (
                      event_id text PRIMARY KEY, forecast_id uuid NOT NULL, revision bigint NOT NULL,
                      source_class text NOT NULL, kind text NOT NULL, payload jsonb NOT NULL,
                      staged_at timestamptz NOT NULL DEFAULT clock_timestamp(), knowledge timestamptz,
                      deliveries int NOT NULL DEFAULT 1, UNIQUE (forecast_id,revision))
                    """.formatted(entries));
            command.execute("""
                    CREATE TABLE IF NOT EXISTS %s (topic text NOT NULL,partition int NOT NULL,record_offset bigint NOT NULL,
                      PRIMARY KEY(topic,partition,record_offset))
                    """.formatted(rejects));
        }
        db.setAutoCommit(false);
    }

    void receive(JsonNode event) throws SQLException {
        LaneEvent.validate(json,event,recipient);
        String id=field(event,"eventId");
        String job=field(event,"forecastId");
        try {
            try (var p=db.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")) {
                p.setString(1,entries+"/"+job);
                p.execute();
            }
            try(var p=db.prepareStatement("""
                    SELECT payload FROM %s WHERE forecast_id=?::uuid LIMIT 1
                    """.formatted(entries))) {
                p.setString(1,job);
                try(var rs=p.executeQuery()) {
                    if (rs.next()) {
                        var previous=json.readTree(rs.getString(1));
                        for (String key:List.of("forecastId","predecessor","model","cut","digest","decision","target","horizon",
                                "sourceClass","publication","recipient")) require(previous.path(key).equals(event.path(key)));
                    }
                }
            }
            try (var p=db.prepareStatement("""
                    INSERT INTO %s AS e (event_id,forecast_id,revision,source_class,kind,payload)
                    VALUES(?,?::uuid,?,?,?,?::jsonb) ON CONFLICT(event_id)
                    DO UPDATE SET deliveries=e.deliveries+1 WHERE e.payload=excluded.payload
                    """.formatted(entries))) {
                p.setString(1,id);
                p.setString(2,job);
                p.setLong(3,event.path("revision").asLong());
                p.setString(4,field(event,"sourceClass"));
                p.setString(5,field(event,"kind"));
                p.setString(6,event.toString());
                require(p.executeUpdate()==1);
            }
            db.commit();
            try (var p=db.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")) {
                p.setString(1,entries);
                p.execute();
            }
            // The second transaction witnesses a previously committed receipt and allocates monotonic knowledge.
            try (var p=db.prepareStatement("""
                    UPDATE %s SET knowledge=greatest(clock_timestamp(),(SELECT max(knowledge)+interval '1 microsecond' FROM %s))
                    WHERE event_id=? AND knowledge IS NULL
                    """.formatted(entries,entries))) {
                p.setString(1,id);
                p.executeUpdate();
            }
            db.commit();
        } catch (SQLException | RuntimeException rejected) {
            try { db.rollback(); } catch (SQLException rollback) { rejected.addSuppressed(rollback); }
            throw rejected;
        }
    }

    void rejected(String topic,int partition,long offset) throws SQLException {
        try (var p=db.prepareStatement("INSERT INTO "+rejects+" VALUES (?,?,?) ON CONFLICT DO NOTHING")) {
            p.setString(1,topic);
            p.setInt(2,partition);
            p.setLong(3,offset);
            p.executeUpdate();
            db.commit();
        }
    }

    JsonNode forecast(String job,String source,Instant knowledgeCut,Instant now) throws SQLException {
        try (var p=db.prepareStatement("""
                SELECT f.payload FROM %s f
                WHERE f.forecast_id=?::uuid AND f.source_class=? AND f.kind='FORECAST'
                  AND f.knowledge<? AND (f.payload->>'publication')::timestamptz<?
                  AND (f.payload->>'expiresAt')::timestamptz>?
                  AND NOT EXISTS (SELECT 1 FROM %s x WHERE x.knowledge<?
                         AND (x.forecast_id=f.forecast_id AND x.kind='INVALIDATION'
                           OR x.kind='FORECAST' AND x.source_class=f.source_class
                              AND x.payload->>'predecessor'=f.forecast_id::text))
                ORDER BY f.revision DESC LIMIT 1
                """.formatted(entries,entries))) {
            p.setString(1,job);
            p.setString(2,source);
            p.setObject(3,utc(knowledgeCut));
            p.setObject(4,utc(knowledgeCut));
            p.setObject(5,utc(now));
            p.setObject(6,utc(now));
            return first(p);
        } finally { db.commit(); }
    }

    JsonNode outcome(String job,String subject,Instant knowledgeCut,Instant now) throws SQLException {
        try (var p=db.prepareStatement("""
                WITH RECURSIVE lineage AS (
                    SELECT o.payload,o.revision FROM %1$s o
                    WHERE o.forecast_id=?::uuid AND o.kind='OUTCOME'
                      AND o.payload#>>'{outcome,subject}'=? AND o.knowledge<?
                      AND o.payload#>>'{outcome,predecessor}' IS NULL
                      AND EXISTS (SELECT 1 FROM %1$s f WHERE f.forecast_id=o.forecast_id
                            AND f.kind='FORECAST' AND f.revision<o.revision AND f.knowledge<?)
                    UNION ALL
                    SELECT next.payload,next.revision FROM %1$s next JOIN lineage parent
                    ON next.payload#>>'{outcome,predecessor}'=parent.payload#>>'{outcome,revision}'
                    WHERE next.forecast_id=?::uuid AND next.kind='OUTCOME'
                      AND next.payload#>>'{outcome,subject}'=? AND next.knowledge<? AND next.revision>parent.revision
                ) SELECT payload FROM lineage ORDER BY revision DESC LIMIT 1
                """.formatted(entries))) {
            p.setString(1,job);
            p.setString(2,subject);
            p.setObject(3,utc(knowledgeCut));
            p.setObject(4,utc(knowledgeCut));
            p.setString(5,job);
            p.setString(6,subject);
            p.setObject(7,utc(knowledgeCut));
            var event=first(p);
            return event!=null && Instant.parse(field(event,"expiresAt")).isAfter(now)?event:null;
        } finally { db.commit(); }
    }

    private JsonNode first(PreparedStatement p) throws SQLException {
        try(var rs=p.executeQuery()) { return rs.next()?json.readTree(rs.getString(1)):null; }
    }

    private static OffsetDateTime utc(Instant value) { return value.atOffset(ZoneOffset.UTC); }
}
