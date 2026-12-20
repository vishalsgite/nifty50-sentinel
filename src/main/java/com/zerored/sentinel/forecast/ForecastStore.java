package com.zerored.sentinel.forecast;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.zerored.sentinel.forecast.ForecastCatalog.field;

final class ForecastStore {
    record Work(UUID id,String cut,String model,String horizon,String state,UUID fence,int attempt,long queueNanos,boolean laneAdmitted) {}

    private final JdbcTemplate sql;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final String authority;
    private final String jobs;
    private final String outcomes;
    private final String inputs;
    private final String sourcesCurrent;
    private final String targetOpen;
    private final int depth;
    private final int attempts;
    private final long leaseMillis;
    private final LaneOutbox outbound;

    ForecastStore(JdbcTemplate sql, TransactionTemplate tx, ObjectMapper json, String schema, int depth,
                  int attempts, long leaseMillis,LaneOutbox outbound) {
        this.sql=sql;
        this.tx=tx;
        this.json=json;
        this.authority=schema+".forecast_authority";
        this.jobs=schema+".forecast_job";
        this.outcomes=schema+".forecast_outcome_evidence";
        this.inputs=schema+".prospective_forecast_input";
        this.sourcesCurrent=schema+".prospective_sources_current";
        this.targetOpen=schema+".prospective_target_open";
        this.depth=depth;
        this.attempts=attempts;
        this.leaseMillis=leaseMillis;
        this.outbound=outbound;
    }

    void register(JsonNode card,String kind) {
        tx.executeWithoutResult(status -> {
            String id=field(card,"id");
            String predecessor=card.path("predecessor").isString()?card.path("predecessor").asString():null;
            if (predecessor!=null) {
                int prior = sql.queryForList("SELECT id FROM "+authority+
                        " WHERE id=? AND kind=? AND (successor IS NULL OR successor=?) FOR UPDATE",
                        String.class,predecessor,kind,id).size();
                ForecastCatalog.require(prior==1);
            }
            sql.update("INSERT INTO "+authority+
                    "(id,kind,registration,published_at,expires_at,predecessor) VALUES (?,?,?::jsonb,?,?,?) ON CONFLICT DO NOTHING",
                    id,kind,card.toString(),OffsetDateTime.parse(field(card,"published")),OffsetDateTime.parse(field(card,"expires")),predecessor);
            ForecastCatalog.require(Boolean.TRUE.equals(sql.queryForObject("SELECT kind=? AND registration=?::jsonb FROM "
                    +authority+" WHERE id=?",Boolean.class,kind,card.toString(),id)));
            if (predecessor!=null) sql.update("UPDATE "+authority+" SET successor=? WHERE id=?",id,predecessor);
        });
    }

    private String grantStatus(String model,String cut,boolean lock) {
        // A publishing or reading transaction serializes against authority revocation.
        var grants = sql.queryForList("""
                SELECT CASE WHEN revoked_at IS NOT NULL THEN 'WITHDRAWN'
                            WHEN successor IS NOT NULL THEN 'SUPERSEDED'
                            WHEN published_at>clock_timestamp() OR expires_at<=clock_timestamp() THEN 'WITHDRAWN'
                            ELSE 'ACTIVE' END FROM %s
                WHERE (id=? AND kind='MODEL') OR (id=? AND kind='CUT') ORDER BY id%s
                """.formatted(authority,lock?" FOR SHARE":""),String.class,model,cut);
        if (grants.size()!=2 || grants.contains("WITHDRAWN")) return "WITHDRAWN";
        if (!sourcesCurrent(cut)) return "WITHDRAWN";
        return grants.contains("SUPERSEDED")?"SUPERSEDED":"ACTIVE";
    }

    private boolean authorized(String model,String cut,boolean lock) {
        return "ACTIVE".equals(grantStatus(model,cut,lock));
    }

    boolean authorized(Work work) { return authorized(work.model(),work.cut(),false); }

    UUID submit(String model,String cut,String horizon) {
        return tx.execute(status -> {
            sql.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},jobs+"/admission");
            List<UUID> existing = sql.queryForList("SELECT id FROM "+jobs+" WHERE model_id=? AND cut_id=? AND horizon=?",
                    UUID.class,model,cut,horizon);
            if (!existing.isEmpty()) return existing.getFirst();
            if (!authorized(model,cut,false)) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"INELIGIBLE_AUTHORITY");
            if (depth<=pending()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"FORECAST_QUEUE_FULL");
            UUID id=UUID.randomUUID();
            sql.update("""
                    INSERT INTO %s (id,model_id,cut_id,horizon,profile,state,lane_admitted,predecessor)
                    VALUES (?,?,?,?,'MARKET_ONLY','PENDING',?,
                        (SELECT j.id FROM %s j JOIN %s m ON m.successor=? AND m.id=j.model_id
                          WHERE j.cut_id=? AND j.horizon=?))
                    """.formatted(jobs,jobs,authority),id,model,cut,horizon,outbound!=null&&outbound.admission(),model,cut,horizon);
            return id;
        });
    }

    int pending() {
        return sql.queryForObject("SELECT count(*) FROM "+jobs+" WHERE state IN ('PENDING','RUNNING','PREPARED')",Integer.class);
    }

    private static Work row(ResultSet rs,int index) throws SQLException {
        return new Work(rs.getObject("id",UUID.class),rs.getString("cut_id"),rs.getString("model_id"),rs.getString("horizon"),
                rs.getString("state"),rs.getObject("fence",UUID.class),rs.getInt("attempt"),rs.getLong("queue_ns"),rs.getBoolean("lane_admitted"));
    }

    private boolean sourcesCurrent(String cut) {
        return Boolean.TRUE.equals(sql.queryForObject("SELECT "+sourcesCurrent+"(?)",Boolean.class,cut));
    }

    private boolean targetOpen(Work work) {
        return Boolean.TRUE.equals(sql.queryForObject("SELECT "+targetOpen+"(?,?)",Boolean.class,work.cut(),work.horizon()));
    }

    private void targetReached(Work work) {
        sql.update("UPDATE "+jobs+" SET state='FAILED',reason='TARGET_REACHED',lease_until=NULL WHERE id=?",work.id());
    }

    record Input(JsonNode card,String body,JsonNode proof) {}

    Input input(String cut) {
        return sql.query("SELECT a.registration::text,p.body,p.proof::text FROM "+inputs+
                        " p JOIN "+authority+" a ON a.id=p.id WHERE p.id=? AND p.body IS NOT NULL",
                (rs,i)->new Input(json.readTree(rs.getString(1)),rs.getString(2),json.readTree(rs.getString(3))),cut)
                .stream().findFirst().orElse(null);
    }

    boolean frozen(String model,java.time.Instant decision) {
        return Boolean.TRUE.equals(sql.queryForObject("SELECT EXISTS (SELECT 1 FROM "+inputs+
                " WHERE model_id=? AND decision=?)",Boolean.class,model,decision.atOffset(java.time.ZoneOffset.UTC)));
    }

    void freeze(JsonNode card, String body, JsonNode proof, String model, java.time.Instant t, UUID edition,
                String benchmark, List<UUID> cash, List<UUID> index, List<String> horizons) {
        tx.executeWithoutResult(status -> {
            sql.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},jobs+"/admission");
            if (frozen(model,t)) return;
            register(card,"CUT");
            String id=field(card,"id");
            sql.update("""
                    INSERT INTO %s (id,model_id,decision,reference_edition,benchmark_source,cash_ids,index_ids,body,proof)
                    VALUES (?,?,?,?,?,string_to_array(?,',')::uuid[],string_to_array(?,',')::uuid[],?,?::jsonb)
                    """.formatted(inputs),id,model,t.atOffset(java.time.ZoneOffset.UTC),edition,benchmark,
                    cash.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")),
                    index.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")),body,proof.toString());
            for (String h:horizons) submit(model,id,h);
        });
    }

    void reconcileInputs(String model) {
        sql.update("""
                WITH closed AS (
                    SELECT a.id FROM %1$s a JOIN %2$s p ON p.id=a.id WHERE p.model_id=? AND a.revoked_at IS NULL
                        AND a.expires_at>clock_timestamp() AND NOT %3$s(p.id)
                    ORDER BY p.decision LIMIT 8 FOR UPDATE OF a SKIP LOCKED
                )
                UPDATE %1$s a SET revoked_at=clock_timestamp() FROM closed WHERE closed.id=a.id
                """.formatted(authority,inputs,sourcesCurrent),model);
        sql.update("""
                UPDATE %1$s p SET body=NULL,proof=NULL WHERE p.id IN (
                    SELECT a.id FROM %2$s a JOIN %1$s p ON p.id=a.id
                    WHERE p.model_id=? AND a.expires_at<=clock_timestamp() AND p.body IS NOT NULL
                    ORDER BY a.expires_at LIMIT 8 FOR UPDATE OF p SKIP LOCKED)
                """.formatted(inputs,authority),model);
    }

    Work claim(String model,List<String> cuts,List<String> horizons) {
        return claim(model,cuts,horizons,false);
    }

    Work claim(String model,List<String> cuts,List<String> horizons,boolean prospective) {
        return tx.execute(status -> {
            List<Work> candidates=sql.query("""
                    SELECT *, (EXTRACT(epoch FROM clock_timestamp()-scheduled_at)*1000000000)::bigint AS queue_ns
                    FROM %s WHERE model_id=? AND (cut_id=ANY(string_to_array(?,','))
                        OR (? AND EXISTS (SELECT 1 FROM %s p WHERE p.id=cut_id AND p.body IS NOT NULL)))
                    AND horizon=ANY(string_to_array(?,','))
                    AND (state='PENDING' OR (state='PREPARED' AND (? OR NOT lane_admitted))
                        OR (state='RUNNING' AND lease_until<=clock_timestamp()))
                    ORDER BY (state='PREPARED') DESC,scheduled_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """.formatted(jobs,inputs),ForecastStore::row,model,String.join(",",cuts),prospective,String.join(",",horizons),outbound!=null);
            if (candidates.isEmpty()) return null;
            Work job=candidates.getFirst();
            if (!authorized(job.model(),job.cut(),true)) {
                sql.update("UPDATE "+jobs+" SET state='WITHDRAWN',reason='AUTHORITY_LOST',lease_until=NULL WHERE id=?",job.id());
                return null;
            }
            if (!targetOpen(job)) {
                targetReached(job);
                return null;
            }
            if ("PREPARED".equals(job.state())) {
                if (job.laneAdmitted() && !outbound.allowVisibility()) return null;
                if (!targetOpen(job)) {
                    targetReached(job);
                    return null;
                }
                // This transaction observes a committed result before creating the visibility witness.
                sql.update("""
                        UPDATE %s SET state=result->>'indexStatus',visible_at=clock_timestamp(),
                        reason=result->>'indexReason',lease_until=NULL WHERE id=?
                        """.formatted(jobs),job.id());
                if (job.laneAdmitted()) outbound.visible(job.id());
                return job;
            }
            if (job.attempt()>=attempts) {
                sql.update("UPDATE "+jobs+" SET state='FAILED',reason='LEASE_EXHAUSTED',lease_until=NULL WHERE id=?",job.id());
                return null;
            }
            var token=UUID.randomUUID();
            sql.update("""
                    UPDATE %s SET state='RUNNING',attempt=attempt+1,fence=?,started_at=clock_timestamp(),
                       lease_until=clock_timestamp()+?*interval '1 millisecond' WHERE id=?
                    """.formatted(jobs),token,leaseMillis,job.id());
            return new Work(job.id(),job.cut(),job.model(),job.horizon(),"RUNNING",token,job.attempt()+1,job.queueNanos(),job.laneAdmitted());
        });
    }

    boolean prepare(Work w,JsonNode result,long inference,long validation) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (!owns(w)) return false;
            if (!authorized(w.model(),w.cut(),true)) {
                withdraw(w);
                return false;
            }
            if (!targetOpen(w)) {
                targetReached(w);
                return false;
            }
            // Compute the digest over PostgreSQL's exact canonical JSONB text, also used at authorized readback.
            String body = sql.queryForObject("SELECT (?::jsonb)::text",String.class,result.toString());
            String digest = ForecastCatalog.digest(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return sql.update("""
                    UPDATE %s SET state='PREPARED',result=?::jsonb,result_digest=?,persisted_at=clock_timestamp(),
                    inference_nanos=?,validation_nanos=?,lease_until=NULL WHERE id=? AND lease_until>clock_timestamp()
                    """.formatted(jobs),body,digest,inference,validation,w.id())==1;
        }));
    }

    void fail(Work w,String reason) {
        tx.executeWithoutResult(status -> {
            if (!owns(w)) return;
            if (!authorized(w.model(),w.cut(),true)) {
                withdraw(w);
                return;
            }
            sql.update("""
                    UPDATE %s SET state=?,reason=?,lease_until=NULL WHERE id=?
                    """.formatted(jobs),w.attempt()>=attempts?"FAILED":"PENDING",reason,w.id());
        });
    }

    private boolean owns(Work w) {
        return !sql.queryForList("SELECT id FROM "+jobs+
                " WHERE id=? AND fence=? AND state='RUNNING' AND lease_until>clock_timestamp() FOR UPDATE",
                UUID.class,w.id(),w.fence()).isEmpty();
    }

    private void withdraw(Work w) {
        sql.update("UPDATE "+jobs+" SET state='WITHDRAWN',reason='AUTHORITY_LOST',lease_until=NULL WHERE id=?",w.id());
    }

    boolean revoke(String id) {
        return sql.update("UPDATE "+authority+" SET revoked_at=coalesce(revoked_at,clock_timestamp()) WHERE id=?",id)==1;
    }

    boolean eligible(String model,String cut) { return authorized(model,cut,false); }

    JsonNode read(UUID id, boolean result, String subject) {
        return tx.execute(status -> {
            var matches=sql.query("SELECT * FROM "+jobs+" WHERE id=?",
                    (rs,i) -> new View(rs.getString("cut_id"),rs.getString("model_id"),rs.getString("horizon"),
                            rs.getString("state"),rs.getInt("attempt"),rs.getString("scheduled_at"),rs.getString("visible_at"),
                            rs.getString("predecessor"),rs.getString("reason"),rs.getString("result"),rs.getString("result_digest"),
                            rs.getLong("inference_nanos"),rs.getLong("validation_nanos"),rs.getBoolean("lane_admitted")),id);
            if (matches.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_FORECAST");
            View v=matches.getFirst();
            String grant=grantStatus(v.model(),v.cut(),true);
            boolean eligible="ACTIVE".equals(grant);
            var envelope=json.createObjectNode().put("id",id.toString()).put("cut",v.cut()).put("model",v.model())
                    .put("horizon",v.horizon()).put("state",eligible?v.state():grant)
                    .put("reason",eligible?v.reason():"AUTHORITY_LOST").put("attempt",v.attempt())
                    .put("scheduledAt",v.scheduled()).put("publishedAt",v.visible()).put("predecessor",v.predecessor())
                    .put("inferenceNanos",v.inferenceNanos()).put("validationNanos",v.validationNanos())
                    .put("publicationIntent",v.laneAdmitted()?"RECIPIENT_ADMITTED":"LOCAL_ONLY")
                    .put("protocol",ForecastCatalog.PROTOCOL).put("qualification",ForecastCatalog.CLASSIFICATION);
            if (!result) return envelope;
            if (!eligible) throw new ResponseStatusException(HttpStatus.GONE,"AUTHORITY_LOST");
            if (v.visible()==null) throw new ResponseStatusException(HttpStatus.CONFLICT,"RESULT_NOT_VISIBLE");
            ForecastCatalog.require(v.digest().equals(ForecastCatalog.digest(v.result().getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            JsonNode persisted=json.readTree(v.result());
            if (subject==null) envelope.set("result",persisted);
            else if (subject.equals(persisted.path("instrument").asString())) {
                envelope.set("result",persisted.deepCopy());
                ((tools.jackson.databind.node.ObjectNode)envelope.path("result")).remove("companies");
            } else {
                for (var company:persisted.path("companies")) {
                    if (subject.equals(company.path("listing").asString())) envelope.set("result",company);
                }
                if (envelope.path("result").isMissingNode()) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_SUBJECT");
            }
            envelope.put("resultDigest",v.digest()).put("target",persisted.path("end").asLong());
            if (subject!=null) envelope.put("outcome",outcome(id,subject,persisted.path("settlement").asLong()));
            return envelope;
        });
    }

    void retireClosedJobs() {
        sql.update("""
                WITH closed AS (
                    SELECT j.id FROM %s j JOIN %s m ON m.id=j.model_id JOIN %s c ON c.id=j.cut_id
                    WHERE j.state IN ('PENDING','RUNNING','PREPARED')
                      AND (m.revoked_at IS NOT NULL OR c.revoked_at IS NOT NULL OR m.successor IS NOT NULL
                        OR c.successor IS NOT NULL OR least(m.expires_at,c.expires_at)<=clock_timestamp())
                    ORDER BY j.scheduled_at LIMIT 16 FOR UPDATE OF j SKIP LOCKED
                )
                UPDATE %s j SET state='WITHDRAWN',reason='AUTHORITY_LOST',lease_until=NULL
                FROM closed WHERE closed.id=j.id
                """.formatted(jobs,authority,authority,jobs));
    }

    void witnessOutcomes() {
        sql.update("""
                WITH candidates AS (
                    SELECT e.job_id,e.subject,e.revision FROM %s e JOIN %s j ON j.id=e.job_id
                    WHERE e.witnessed_at IS NULL AND j.visible_at IS NOT NULL
                      AND e.observed_as_of>(j.result->>'settlement')::bigint
                      AND (j.result->>'instrument'=e.subject OR EXISTS (
                           SELECT 1 FROM jsonb_array_elements(j.result->'companies') c WHERE c->>'listing'=e.subject))
                      AND (e.predecessor IS NULL OR EXISTS (SELECT 1 FROM %s old
                           WHERE old.job_id=e.job_id AND old.subject=e.subject AND old.revision=e.predecessor
                             AND old.witnessed_at IS NOT NULL AND old.observed_as_of<=e.observed_as_of))
                    ORDER BY e.registered_at LIMIT 16 FOR UPDATE OF e SKIP LOCKED
                )
                UPDATE %s e SET witnessed_at=clock_timestamp() FROM candidates c
                WHERE e.job_id=c.job_id AND e.subject=c.subject AND e.revision=c.revision
                """.formatted(outcomes,jobs,outcomes,outcomes));
    }

    private String outcome(UUID job,String subject,long settlement) {
        List<String> rows=sql.queryForList("""
                SELECT CASE WHEN e.evidence_expires_at<=clock_timestamp() THEN 'UNQUALIFIED' ELSE e.disposition END
                FROM %s e WHERE e.job_id=? AND e.subject=? AND e.observed_as_of>?
                AND e.witnessed_at IS NOT NULL AND e.witnessed_at<clock_timestamp()
                AND NOT EXISTS (SELECT 1 FROM %s next WHERE next.job_id=e.job_id AND next.subject=e.subject
                    AND next.predecessor=e.revision AND next.witnessed_at IS NOT NULL AND next.witnessed_at<clock_timestamp())
                """.formatted(outcomes,outcomes),String.class,job,subject,settlement);
        ForecastCatalog.require(rows.size()<=1);
        return rows.isEmpty()?"PENDING":rows.getFirst();
    }

    private record View(String cut,String model,String horizon,String state,int attempt,String scheduled,String visible,
                        String predecessor,String reason,String result,String digest,long inferenceNanos,long validationNanos,boolean laneAdmitted) {}
}
