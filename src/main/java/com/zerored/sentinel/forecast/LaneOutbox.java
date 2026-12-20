package com.zerored.sentinel.forecast;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.field;
import static com.zerored.sentinel.forecast.ForecastCatalog.require;

final class LaneOutbox {
    record Claim(long revision,UUID fence,int attempts) {}
    private record Pending(long revision,int attempts) {}
    private record Job(UUID id,String predecessor,String horizon,String model,String cut,String state,
                       String publication,String expiry,String body,String digest,String closed,JsonNode modelCard) {}
    private record Outcome(UUID job,String subject,String revision,String predecessor,String disposition,
                           long observed,String expiry,String initial) {}

    @FunctionalInterface interface Sender { RecordMetadata send(String key,JsonNode event); }

    private final JdbcTemplate sql;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final String route,events,jobs,authority,outcomes,retries,sourcesCurrent,targetOpen;
    private final String recipient;
    private final OffsetDateTime expires;
    private final int bound, attempts;
    private final long lease;

    LaneOutbox(JdbcTemplate sql,TransactionTemplate tx,ObjectMapper json,String schema,String topic,String recipient,
               String keyId,OffsetDateTime expires,int bound,int attempts,long deadline) {
        this.sql=sql;
        this.tx=tx;
        this.json=json;
        this.recipient=recipient;
        this.expires=expires;
        retries=schema+".forecast_lane_retry";
        this.bound=bound;
        this.attempts=attempts;
        lease=deadline*4+3000;
        route=schema+".forecast_lane_route";
        events=schema+".forecast_lane_outbox";
        authority=schema+".forecast_authority";
        jobs=schema+".forecast_job";
        outcomes=schema+".forecast_outcome_evidence";
        sourcesCurrent=schema+".prospective_sources_current";
        targetOpen=schema+".prospective_target_open";
        tx.executeWithoutResult(status -> {
            sql.update("INSERT INTO "+route+" (topic,recipient,key_id,expires_at) VALUES (?,?,?,?) ON CONFLICT DO NOTHING",
                    topic,recipient,keyId,expires);
            require(Boolean.TRUE.equals(sql.queryForObject("SELECT topic=? AND recipient=? AND key_id=? AND expires_at=? FROM "+route,
                    Boolean.class,topic,recipient,keyId,expires)));
        });
    }

    int pending() {
        return sql.queryForObject("SELECT count(*) FROM "+events+" WHERE state IN ('PENDING','SENDING')",Integer.class);
    }

    private void lockRoute() { sql.query("SELECT singleton FROM "+route+" FOR UPDATE",rs -> {}); }

    boolean admission() {
        return Boolean.TRUE.equals(sql.queryForObject("SELECT expires_at>clock_timestamp() FROM "+route,Boolean.class));
    }

    // Called within the transaction that adds the HTTP visibility witness.
    boolean allowVisibility() {
        lockRoute();
        return pending()<bound;
    }

    void visible(UUID id) {
        require(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        Job job=job(id);
        add(job,"FORECAST","forecast",job.state(),null,
                earlier(Instant.parse(job.expiry()),expires.toInstant()),null);
    }

    private Job job(UUID id) {
        return sql.queryForObject("""
                SELECT j.id,j.predecessor,j.horizon,j.model_id,j.cut_id,j.state,j.visible_at,j.result::text,j.result_digest,
                       least(m.expires_at,c.expires_at) AS expiry,
                       CASE WHEN c.revoked_at IS NOT NULL THEN 'SOURCE_REVOKED'
                            WHEN m.revoked_at IS NOT NULL THEN 'MODEL_REVOKED'
                            WHEN c.successor IS NOT NULL OR m.successor IS NOT NULL THEN 'SUPERSEDED'
                            WHEN least(c.expires_at,m.expires_at)<=clock_timestamp() THEN 'GRANT_EXPIRED' END AS closed,
                       m.registration::text AS model_card
                FROM %s j JOIN %s c ON c.id=j.cut_id JOIN %s m ON m.id=j.model_id WHERE j.id=?
                """.formatted(jobs,authority,authority),(rs,i)->new Job(rs.getObject("id",UUID.class),rs.getString("predecessor"),
                rs.getString("horizon"),rs.getString("model_id"),rs.getString("cut_id"),rs.getString("state"),
                rs.getObject("visible_at",OffsetDateTime.class).toInstant().toString(),
                rs.getObject("expiry",OffsetDateTime.class).toInstant().toString(),rs.getString("result"),
                rs.getString("result_digest"),rs.getString("closed"),json.readTree(rs.getString("model_card"))),id);
    }

    private void add(Job j,String kind,String item,String disposition,ObjectNode outcome,Instant expiry,String reason) {
        JsonNode body=json.readTree(j.body());
        Instant now=sql.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
        ObjectNode e=json.createObjectNode().put("schema",LaneEvent.VERSION).put("eventId",LaneEvent.id(recipient,j.id().toString(),item))
                .put("kind",kind).put("forecastId",j.id().toString()).put("predecessor",j.predecessor())
                .put("recipient",recipient).put("horizon",j.horizon()).put("profile",ForecastCatalog.PROFILE)
                .put("decision",body.path("decision").asLong()).put("target",body.path("end").asLong())
                .put("publication",j.publication()).put("recorded",now.toString()).put("expiresAt",expiry.toString())
                .put("sourceClass",field(body,"sourceDisposition")).put("model",j.model()).put("cut",j.cut())
                .put("digest",j.digest()).put("disposition",disposition).put("forecastJson","FORECAST".equals(kind)?j.body():null)
                .put("outOfFold",false).put("trainingEligible",false);
        if ("FORECAST".equals(kind)) {
            e.putObject("lineage").put("training",field(j.modelCard().path("training"),j.horizon()))
                    .put("calibration",field(j.modelCard().path("calibration"),j.horizon()))
                    .put("modelRegistration",field(j.modelCard(),"artifact"))
                    .put("featureSchema",field(body,"featureSchema")).put("reference",field(body,"edition"))
                    .put("inputRevision",field(body,"inputs")).put("sourceGrant",field(body,"sourceGrant"));
        } else e.putNull("lineage");
        if (outcome==null) e.putNull("outcome");
        else e.set("outcome",outcome);
        String state=reason==null && now.isBefore(expiry)?"PENDING":"SUPPRESSED";
        sql.update("""
                INSERT INTO %s(event_id,job_id,kind,item,payload,state,reason)
                VALUES(?,?,?,?,?::jsonb,?,?) ON CONFLICT(event_id) DO NOTHING
                """.formatted(events),e.path("eventId").asString(),j.id(),kind,item,e.toString(),state,
                "SUPPRESSED".equals(state)?(reason==null?"AUTHORITY_EXPIRED":reason):null);
    }

    private static Instant earlier(Instant a,Instant b) { return a.isBefore(b)?a:b; }

    void reconcile() {
        tx.executeWithoutResult(status -> {
            lockRoute();
            int slots=Math.min(8,bound-pending());
            if (slots<=0) return;
            var closed=sql.queryForList("""
                    SELECT f.job_id FROM %s f JOIN %s j ON j.id=f.job_id
                    JOIN %s m ON m.id=j.model_id JOIN %s c ON c.id=j.cut_id
                    WHERE f.kind='FORECAST' AND (m.revoked_at IS NOT NULL OR c.revoked_at IS NOT NULL
                        OR m.successor IS NOT NULL OR c.successor IS NOT NULL OR least(m.expires_at,c.expires_at)<=clock_timestamp())
                    AND NOT EXISTS (SELECT 1 FROM %s already WHERE already.job_id=f.job_id AND already.item='closed')
                    ORDER BY f.revision LIMIT ?
                    """.formatted(events,jobs,authority,authority,events),UUID.class,slots);
            for (var id:closed) {
                Job job=job(id);
                add(job,"INVALIDATION","closed",job.closed(),null,expires.toInstant(),null);
            }
            slots-=closed.size();
            if (slots<=0) return;
            List<Outcome> settlements=sql.query("""
                    SELECT o.*,f.state AS initial_state FROM %s o JOIN %s f ON f.job_id=o.job_id AND f.kind='FORECAST'
                    WHERE o.witnessed_at IS NOT NULL AND f.state IN ('SENT','FAILED','SUPPRESSED')
                    AND NOT EXISTS (SELECT 1 FROM %s done WHERE done.job_id=o.job_id AND done.item='outcome:'||o.subject||':'||o.revision)
                    ORDER BY o.witnessed_at,o.revision LIMIT ?
                    """.formatted(outcomes,events,events),(rs,i)->new Outcome(rs.getObject("job_id",UUID.class),
                            rs.getString("subject"),rs.getString("revision"),rs.getString("predecessor"),rs.getString("disposition"),
                            rs.getLong("observed_as_of"),rs.getObject("evidence_expires_at",OffsetDateTime.class).toInstant().toString(),
                            rs.getString("initial_state")),slots);
            for (var o:settlements) {
                Job job=job(o.job());
                var detail=json.createObjectNode().put("subject",o.subject()).put("revision",o.revision())
                        .put("predecessor",o.predecessor()).put("observedAsOf",o.observed());
                Instant expiry=earlier(earlier(expires.toInstant(),Instant.parse(job.expiry())),Instant.parse(o.expiry()));
                add(job,"OUTCOME","outcome:"+o.subject()+":"+o.revision(),o.disposition(),detail,expiry,
                        !"SENT".equals(o.initial())?"INITIAL_NOT_DELIVERED":job.closed()==null?null:"AUTHORITY_CLOSED");
            }
        });
    }

    Claim claim() {
        return tx.execute(status -> {
            var rows=sql.query("""
                    SELECT e.revision,e.attempts FROM %s e
                    WHERE ((e.state='PENDING' AND e.next_at<=clock_timestamp()) OR
                        (e.state='SENDING' AND e.lease_until<=clock_timestamp()))
                    AND NOT EXISTS (SELECT 1 FROM %s prior WHERE prior.job_id=e.job_id AND prior.revision<e.revision
                        AND prior.state IN ('PENDING','SENDING'))
                    ORDER BY (e.kind='INVALIDATION') DESC,e.revision LIMIT 1 FOR UPDATE OF e SKIP LOCKED
                    """.formatted(events,events),(rs,i)->new Pending(rs.getLong(1),rs.getInt(2)));
            if (rows.isEmpty()) return null;
            Pending row=rows.getFirst();
            if (row.attempts()>=attempts) {
                sql.update("UPDATE "+events+" SET state='FAILED',reason='ATTEMPTS_EXHAUSTED' WHERE revision=?",row.revision());
                return null;
            }
            UUID fence=UUID.randomUUID();
            sql.update("""
                    UPDATE %s SET state='SENDING',attempts=attempts+1,fence=?,first_claimed_at=coalesce(first_claimed_at,clock_timestamp()),
                       lease_until=clock_timestamp()+?*interval '1 millisecond' WHERE revision=?
                    """.formatted(events),fence,lease,row.revision());
            return new Claim(row.revision(),fence,row.attempts()+1);
        });
    }

    void retry(Claim c) {
        sql.update("""
                UPDATE %s SET state=?,reason=?,next_at=clock_timestamp()+?*interval '1 millisecond'
                WHERE revision=? AND fence=? AND state='SENDING'
                """.formatted(events),c.attempts()>=attempts?"FAILED":"PENDING","TRANSPORT_UNCONFIRMED",
                Math.min(10000,200L*c.attempts()),c.revision(),c.fence());
    }

    boolean operatorRetry(String eventId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            lockRoute();
            if (pending()>=bound) return false;
            var rows=sql.query("""
                    SELECT payload::text,attempts,reason FROM %s WHERE event_id=? AND state='FAILED' FOR UPDATE
                    """.formatted(events),(rs,i)->new OperatorRetry(json.readTree(rs.getString(1)),rs.getInt(2),rs.getString(3)),eventId);
            if (rows.isEmpty()) return false;
            OperatorRetry prior=rows.getFirst();
            Instant now=sql.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
            if (!now.isBefore(Instant.parse(field(prior.event(),"expiresAt")))
                    || (!"INVALIDATION".equals(field(prior.event(),"kind")) && !active(prior.event()))) return false;
            sql.update("INSERT INTO "+retries+"(event_id,prior_attempts,prior_reason) VALUES (?,?,?)",
                    eventId,prior.attempts(),prior.reason());
            sql.update("""
                    UPDATE %s SET state='PENDING',attempts=0,fence=NULL,lease_until=NULL,
                      reason='OPERATOR_RETRY',next_at=clock_timestamp() WHERE event_id=?
                    """.formatted(events),eventId);
            return true;
        }));
    }

    private record OperatorRetry(JsonNode event,int attempts,String reason) {}

    void deliver(Claim c,Sender sender) {
        tx.executeWithoutResult(status -> {
            var rows=sql.query("""
                    SELECT payload::text FROM %s WHERE revision=? AND fence=? AND state='SENDING'
                    AND lease_until>clock_timestamp() FOR UPDATE
                    """.formatted(events),(rs,i)->(ObjectNode)json.readTree(rs.getString(1)),c.revision(),c.fence());
            if (rows.isEmpty()) return;
            ObjectNode event=rows.getFirst().put("revision",c.revision());
            boolean grant="INVALIDATION".equals(field(event,"kind")) || active(event);
            Instant now=sql.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
            if (!grant || !now.isBefore(Instant.parse(field(event,"expiresAt")))) {
                sql.update("UPDATE "+events+" SET state='SUPPRESSED',reason='AUTHORITY_CLOSED' WHERE revision=?",c.revision());
                return;
            }
            LaneEvent.validate(json,event,recipient);
            // The row and source grant locks cover the broker transaction. A crash after broker commit
            // leaves this SQL transaction unacknowledged. The next attempt retains the exact event id.
            RecordMetadata ack=sender.send(field(event,"forecastId"),event);
            sql.update("""
                    UPDATE %s SET state='SENT',kafka_committed_at=clock_timestamp(),kafka_partition=?,kafka_offset=?,reason=NULL
                    WHERE revision=? AND fence=?
                    """.formatted(events),ack.partition(),ack.offset(),c.revision(),c.fence());
        });
    }

    private boolean active(JsonNode event) {
        var checks=sql.queryForList("""
                SELECT revoked_at IS NULL AND successor IS NULL AND expires_at>clock_timestamp()
                   AND published_at<=clock_timestamp() FROM %s WHERE id IN (?,?) ORDER BY id FOR SHARE
                """.formatted(authority),Boolean.class,field(event,"cut"),field(event,"model"));
        if (checks.size()!=2 || !checks.stream().allMatch(Boolean.TRUE::equals)) return false;
        if (!Boolean.TRUE.equals(sql.queryForObject("SELECT "+sourcesCurrent+"(?)",Boolean.class,field(event,"cut")))) return false;
        return (!"FORECAST".equals(field(event,"kind")) || Boolean.TRUE.equals(sql.queryForObject("SELECT "+targetOpen+"(?,?)",
                Boolean.class,field(event,"cut"),field(event,"horizon"))));

    }
}
