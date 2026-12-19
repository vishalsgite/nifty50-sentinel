package com.zerored.sentinel.intelligence.gmie;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Repository
@DependsOnDatabaseInitialization
public class GmieProgress {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final String prefix;

    public GmieProgress(JdbcTemplate jdbc,PlatformTransactionManager manager,SentinelSettings settings) {
        this.jdbc=jdbc;
        transactions=new TransactionTemplate(manager);
        transactions.setTimeout(10);
        prefix=settings.storage().schema()+".";
    }

    public record Claim(UUID id,UUID fence,Instant decision,int horizon,int attempts,Instant expires) {
        GmieFixtureClient.Request request(GmieInstallation installation) {
            return new GmieFixtureClient.Request(installation.plan(),decision,horizon,id.toString());
        }
    }

    public record Visible(String status,UUID request,Instant received,Instant available,Instant expires,GmieWire.Frame frame) {}

    public void install(GmieInstallation installed) {
        jdbc.update("""
                INSERT INTO %1$sgmie_fixture_grant(plan_id,binding,rights_reference,expires_at)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """.formatted(prefix),installed.plan().id(),installed.binding(),installed.rightsReference(),sql(installed.storeUntil()));
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM %1$sgmie_fixture_grant WHERE plan_id=? AND binding=?)
                """.formatted(prefix),Boolean.class,installed.plan().id(),installed.binding()))) {
            throw new IllegalArgumentException("The older GMIE binding requires explicit revocation before replacement");
        }
    }

    public boolean entitled(GmieInstallation installed) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM %1$sgmie_fixture_grant WHERE plan_id=? AND binding=?
                    AND revoked_at IS NULL AND expires_at>clock_timestamp())
                """.formatted(prefix),Boolean.class,installed.plan().id(),installed.binding()));
    }

    public boolean revoke(GmieInstallation installed) {
        return jdbc.update("""
                UPDATE %1$sgmie_fixture_grant SET revoked_at=clock_timestamp() WHERE plan_id=? AND binding=? AND revoked_at IS NULL
                """.formatted(prefix),installed.plan().id(),installed.binding())==1;
    }

    public void enqueue(GmieInstallation installed,Instant decision,int horizon,Duration freshness) {
        if (!installed.plan().minutes().contains(horizon)||!ReferenceFormat.instant(decision)) {
            throw new IllegalArgumentException("GMIE request outside installed scope");
        }
        var expires=decision.plus(freshness);
        jdbc.update("""
                INSERT INTO %1$sgmie_fixture_request(id,plan_id,binding,decision_at,horizon,expires_at)
                SELECT ?,plan_id,binding,?,?,LEAST(expires_at,?) FROM %1$sgmie_fixture_grant
                WHERE plan_id=? AND binding=? AND revoked_at IS NULL AND LEAST(expires_at,?)>clock_timestamp()
                ON CONFLICT DO NOTHING
                """.formatted(prefix),UUID.randomUUID(),sql(decision),horizon,sql(expires),
                installed.plan().id(),installed.binding(),sql(expires));
    }

    public Claim claim(GmieInstallation installed,Duration lease) {
        return jdbc.query("""
                WITH selected AS (
                    SELECT r.id FROM %1$sgmie_fixture_request r JOIN %1$sgmie_fixture_grant g USING(plan_id,binding)
                    WHERE r.plan_id=? AND r.binding=? AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
                        AND r.status='READY' AND r.attempts<3 AND r.due_at<=clock_timestamp()
                        AND r.expires_at>clock_timestamp() AND (r.lease_until IS NULL OR r.lease_until<=clock_timestamp())
                    ORDER BY r.due_at,r.id LIMIT 1 FOR UPDATE OF r SKIP LOCKED
                )
                UPDATE %1$sgmie_fixture_request r
                SET fence=?,lease_until=clock_timestamp()+make_interval(secs=>?),attempts=r.attempts+1
                FROM selected WHERE r.id=selected.id
                RETURNING r.id,r.fence,r.decision_at,r.horizon,r.attempts,r.expires_at
                """.formatted(prefix),(rs,i)->new Claim(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                rs.getObject(3,OffsetDateTime.class).toInstant(),rs.getInt(4),rs.getInt(5),
                rs.getObject(6,OffsetDateTime.class).toInstant()),installed.plan().id(),installed.binding(),
                UUID.randomUUID(),lease.toSeconds()).stream().findFirst().orElse(null);
    }

    public boolean complete(GmieInstallation installed,Claim claim,GmieFixtureClient.Result result) {
        return Boolean.TRUE.equals(transactions.execute(ignored->{
            var allowed=jdbc.query("""
                    SELECT r.id FROM %1$sgmie_fixture_request r JOIN %1$sgmie_fixture_grant g USING(plan_id,binding)
                    WHERE r.id=? AND r.fence=? AND r.plan_id=? AND r.binding=? AND r.status='READY'
                        AND r.lease_until>clock_timestamp() AND r.expires_at>clock_timestamp()
                        AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
                    FOR UPDATE OF r FOR SHARE OF g
                    """.formatted(prefix),(rs,i)->rs.getObject(1,UUID.class),
                    claim.id(),claim.fence(),installed.plan().id(),installed.binding());
            if (allowed.isEmpty()) return false;

            var receipt=result.receipt();
            if (receipt!=null) {
                persist(installed,claim,receipt);
            } else {
                var state=result.status().name();
                Instant due=null;
                if (claim.attempts()<3&&retryable(result.status())) {
                    var minimum=now().plusSeconds(1L<<claim.attempts());
                    due=result.retryNotBefore()!=null&&result.retryNotBefore().isAfter(minimum)?result.retryNotBefore():minimum;
                    if (due.isBefore(claim.expires())) state="READY";
                }
                finish(claim,state,null,null,due);
            }
            return true;
        }));
    }

    private void persist(GmieInstallation installed,Claim claim,GmieFixtureClient.Receipt receipt) {
        if (!receipt.matches(claim.request(installed))) {
            finish(claim,"INCOMPATIBLE",null,null,null);
            return;
        }
        var frame=receipt.frame();
        var upstreamExpiry=Instant.parse(frame.expires());
        var expires=List.of(upstreamExpiry,installed.storeUntil(),claim.expires()).stream().min(Instant::compareTo).orElseThrow();
        if (!receipt.receivedAt().isBefore(expires)||!now().isBefore(expires)) {
            finish(claim,"EXPIRED",null,null,null);
            return;
        }
        var key=frame.assessmentId();
        var encoded=ReferenceFormat.mapper().writeValueAsString(frame);
        int inserted=jdbc.update("""
                INSERT INTO %1$sgmie_fixture_assessment(plan_id,binding,assessment_id,decision_id,payload,expires_at)
                VALUES (?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """.formatted(prefix),installed.plan().id(),installed.binding(),key,frame.decisionId(),encoded,sql(expires));
        if (inserted==0) {
            var prior=jdbc.queryForObject("""
                    SELECT payload FROM %1$sgmie_fixture_assessment WHERE plan_id=? AND binding=? AND assessment_id=?
                    """.formatted(prefix),String.class,installed.plan().id(),installed.binding(),key);
            var original=decode(prior);
            if (!original.decisionId().equals(frame.decisionId())||original.state()!=frame.state()
                    ||!Objects.equals(original.expires(),frame.expires())||!original.rows().equals(frame.rows())) {
                finish(claim,"CONFLICTING",null,null,null);
                return;
            }
        }
        finish(claim,"STORED",key,receipt.receivedAt(),null);
    }

    private void finish(Claim claim,String status,String assessment,Instant received,Instant next) {
        jdbc.update("""
                UPDATE %1$sgmie_fixture_request SET status=?,assessment_id=?,received_at=?,due_at=COALESCE(?,due_at),
                    fence=NULL,lease_until=NULL
                WHERE id=? AND fence=?
                """.formatted(prefix),status,assessment,received==null?null:sql(received),next==null?null:sql(next),
                claim.id(),claim.fence());
    }

    /** A recovery pass sees only completed submissions and establishes their independent knowledge clock. */
    public int witness() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("GMIE witness requires a separate transaction");
        }
        return jdbc.update("""
                WITH pending AS (
                    SELECT id,status FROM %1$sgmie_fixture_request
                    WHERE available_at IS NULL AND status<>'READY'
                    ORDER BY due_at,id LIMIT 64 FOR UPDATE SKIP LOCKED
                )
                UPDATE %1$sgmie_fixture_request r SET
                    status=CASE WHEN p.status='STORED' THEN 'COMPLETE' ELSE p.status END,available_at=clock_timestamp()
                FROM pending p WHERE r.id=p.id
                """.formatted(prefix));
    }

    public Visible latest(GmieInstallation installed,int horizon,Instant market,Instant knowledge,Duration maxAge) {
        if (!entitled(installed)) return new Visible("DENIED",null,null,null,null,null);
        return jdbc.query("""
                SELECT r.status,r.id,r.available_at,LEAST(r.expires_at,a.expires_at),a.payload,r.received_at,clock_timestamp()
                FROM %1$sgmie_fixture_request r
                JOIN %1$sgmie_fixture_grant g USING(plan_id,binding)
                LEFT JOIN %1$sgmie_fixture_assessment a USING(plan_id,binding,assessment_id)
                WHERE r.plan_id=? AND r.binding=? AND r.horizon=? AND r.decision_at<=? AND r.decision_at>=?
                    AND r.available_at<? AND (r.received_at IS NULL OR r.received_at<?)
                    AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
                ORDER BY r.decision_at DESC LIMIT 1
                """.formatted(prefix),(rs,i)->{
                    var expires=rs.getObject(4,OffsetDateTime.class).toInstant();
                    var reference=rs.getObject(2,UUID.class);
                    var known=rs.getObject(3,OffsetDateTime.class).toInstant();
                    var receipt=rs.getObject(6,OffsetDateTime.class);
                    var received=receipt==null?null:receipt.toInstant();
                    if (!knowledge.isBefore(expires)||!rs.getObject(7,OffsetDateTime.class).toInstant().isBefore(expires)) {
                        return new Visible("STALE",reference,received,known,expires,null);
                    }
                    return new Visible(rs.getString(1),reference,received,known,expires,rs.getString(5)==null?null:decode(rs.getString(5)));
                },installed.plan().id(),installed.binding(),horizon,sql(market),sql(market.minus(maxAge)),sql(knowledge),
                sql(knowledge)).stream().findFirst().orElse(new Visible("MISSING",null,null,null,null,null));
    }

    public boolean knownPredecessor(GmieInstallation installed,String family,String id,String revision,Instant before) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM %1$sgmie_fixture_request r JOIN %1$sgmie_fixture_assessment a
                         USING(plan_id,binding,assessment_id)
                    JOIN %1$sgmie_fixture_grant g USING(plan_id,binding)
                    WHERE r.plan_id=? AND r.binding=? AND r.available_at<? AND r.status='COMPLETE'
                        AND a.expires_at>clock_timestamp() AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
                        AND a.payload::jsonb->'rows' @> jsonb_build_array(jsonb_build_object(
                            'family',?::text,'subject',?::text,'revision',?::text)))
                """.formatted(prefix),Boolean.class,installed.plan().id(),installed.binding(),sql(before),family,id,revision));
    }

    public Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
    }

    public void maintain() {
        jdbc.update("""
                WITH exhausted AS (
                    SELECT id FROM %1$sgmie_fixture_request WHERE status='READY' AND attempts=3
                    AND (lease_until IS NULL OR lease_until<=clock_timestamp()) LIMIT 64 FOR UPDATE SKIP LOCKED
                )
                UPDATE %1$sgmie_fixture_request r SET status='RETRY_EXHAUSTED',fence=NULL,lease_until=NULL
                FROM exhausted WHERE r.id=exhausted.id
                """.formatted(prefix));
        jdbc.update("""
                DELETE FROM %1$sgmie_fixture_assessment WHERE ctid IN (
                    SELECT a.ctid FROM %1$sgmie_fixture_assessment a JOIN %1$sgmie_fixture_grant g USING(plan_id,binding)
                    WHERE g.revoked_at IS NOT NULL LIMIT 64 FOR UPDATE OF a SKIP LOCKED)
                """.formatted(prefix));
        jdbc.update("""
                DELETE FROM %1$scompany_fixture_revision WHERE ctid IN (
                    SELECT c.ctid FROM %1$scompany_fixture_revision c WHERE c.profile='GMIE_SYNTHETIC' AND EXISTS (
                        SELECT 1 FROM %1$sgmie_fixture_grant g WHERE g.revoked_at IS NOT NULL
                            AND c.payload::jsonb->'plans' @> jsonb_build_array(jsonb_build_object(
                                'plan',g.plan_id::text,'binding',g.binding)))
                    LIMIT 64 FOR UPDATE SKIP LOCKED)
                """.formatted(prefix));
        for (var relation:List.of("gmie_fixture_request","gmie_fixture_assessment","company_fixture_revision")) {
            var expiry=relation.equals("company_fixture_revision")?"retain_until":"expires_at";
            jdbc.update("DELETE FROM "+prefix+relation+" WHERE ctid IN (SELECT ctid FROM "+prefix+relation+
                    " WHERE "+expiry+"<=clock_timestamp() ORDER BY "+expiry+" LIMIT 64 FOR UPDATE SKIP LOCKED)");
        }
    }

    private static GmieWire.Frame decode(String payload) {
        return GmieWire.decode(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static boolean retryable(GmieFixtureClient.Status status) {
        return switch (status) {
            case DEADLINE,THROTTLED,UNAVAILABLE,INTERRUPTED,FIXTURE_LIMIT -> true;
            default -> false;
        };
    }
}
