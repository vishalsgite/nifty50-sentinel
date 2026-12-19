package com.zerored.sentinel.intelligence;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
@DependsOnDatabaseInitialization
public class CalculationLedger {
    public record Draft(String family, UUID subject, String variant, Instant marketCut, Instant inputCut,
                        List<String> references, Object result, UUID predecessor, Instant retainUntil) {}
    public record Revision(UUID id, UUID predecessor, Instant marketCut, Instant inputCut, Instant knownAt,
                           String payload, String inputIds) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String prefix;
    private final tools.jackson.databind.json.JsonMapper json = ReferenceFormat.mapper();

    public CalculationLedger(JdbcTemplate jdbc, PlatformTransactionManager manager, SentinelSettings settings) {
        this.jdbc = jdbc;
        tx = new TransactionTemplate(manager);
        tx.setTimeout(15);
        prefix = settings.storage().schema() + ".";
    }

    public UUID append(Draft draft) {
        return persist(draft,null);
    }

    public UUID appendOperational(Draft draft,CalculationDispatch.Work claim) {
        java.util.Objects.requireNonNull(claim,"Current calculation claim required");
        if (!claim.subject().equals(draft.subject())
                || ("technical".equals(draft.family()) != List.of("LIVE","HISTORY").contains(claim.kind()))) {
            throw new IllegalArgumentException("Calculation claim scope mismatch");
        }
        return persist(draft,claim);
    }

    private UUID persist(Draft draft,CalculationDispatch.Work claim) {
        if (!List.of("technical","fundamental").contains(draft.family()) || draft.subject() == null
                || !ReferenceFormat.matches(draft.variant(),"[A-Za-z0-9_.:/-]{1,120}")
                || !ReferenceFormat.instant(draft.marketCut()) || !ReferenceFormat.instant(draft.inputCut())
                || draft.inputCut().isBefore(draft.marketCut()) || !ReferenceFormat.instant(draft.retainUntil())
                || !draft.retainUntil().isAfter(draft.inputCut()) || draft.references() == null
                || draft.references().size() > 12_016 || draft.references().stream().anyMatch(r -> r == null || r.length() > 200)
                || draft.result() == null) throw new IllegalArgumentException("Invalid calculation evidence");
        String payload = json.writeValueAsString(draft.result());
        String inputs = json.writeValueAsString(draft.references());
        String series = draft.family() + "/" + draft.subject() + "/" + draft.variant() + "/" + draft.marketCut();
        String provenance = MarketNormalizer.digest(inputs.getBytes(StandardCharsets.UTF_8));
        String content = MarketNormalizer.digest(payload.getBytes(StandardCharsets.UTF_8));
        UUID id = UUID.nameUUIDFromBytes((series + "/" + draft.inputCut() + "/" + provenance).getBytes(StandardCharsets.UTF_8));
        return tx.execute(ignored -> {
            var grant=claim==null?null:lockClaim(claim).grant();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> {}, prefix + series);
            Instant now = databaseNow();
            if (draft.inputCut().isAfter(now) || !now.isBefore(draft.retainUntil())) {
                throw new IllegalArgumentException("Calculation cut or retention unavailable");
            }
            jdbc.update("""
                    UPDATE %1$scalculation_revision candidate SET publication_abandoned_at=clock_timestamp()
                    WHERE series_key=? AND known_at IS NULL AND publication_abandoned_at IS NULL
                        AND dispatch_kind IS NOT NULL AND NOT EXISTS (
                            SELECT 1 FROM %1$scalculation_dispatch_grant g WHERE g.kind=candidate.dispatch_kind
                                AND g.grant_id=candidate.dispatch_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
                    """.formatted(prefix),series);
            var previous = jdbc.query("""
                    SELECT payload_sha256,publication_abandoned_at IS NULL
                    FROM %1$scalculation_revision WHERE id=?
                    """.formatted(prefix),(rs,i) -> new Existing(rs.getString(1),rs.getBoolean(2)),id);
            if (!previous.isEmpty()) {
                if (!previous.getFirst().usable() || !content.equals(previous.getFirst().content())) {
                    throw new IllegalArgumentException("Calculation identity conflict");
                }
                return id;
            }
            var head = jdbc.query("""
                    SELECT id,input_cut,input_sha256,retain_until,invalidated_at,known_at,dispatch_grant_id
                    FROM %1$scalculation_revision WHERE series_key=? AND publication_abandoned_at IS NULL
                    ORDER BY input_cut DESC LIMIT 1
                    """.formatted(prefix),(rs,i) -> new Head(rs.getObject(1,UUID.class),instant(rs.getObject(2,OffsetDateTime.class)),
                    rs.getString(3),instant(rs.getObject(4,OffsetDateTime.class)),rs.getObject(5)!=null,
                    rs.getObject(6)!=null,rs.getObject(7,UUID.class)),series).stream().findFirst().orElse(null);
            if (head!=null&&!head.witnessed()&&!java.util.Objects.equals(grant,head.grant())) {
                throw new IllegalStateException("Previous calculation needs durable publication before another grant can advance it");
            }
            if (claim!=null && head!=null) {
                if (draft.inputCut().isBefore(head.cut())) return head.id();
                if (!head.invalidated() && provenance.equals(head.inputSha()) && now.isBefore(head.retainUntil())
                        && !draft.retainUntil().isBefore(head.retainUntil()) && sameResult(head.id(),payload)) return head.id();
            }
            UUID predecessor = claim!=null && head != null ? head.id() : draft.predecessor();
            if ((head == null && predecessor != null)
                    || (head != null && (!head.id().equals(predecessor) || !draft.inputCut().isAfter(head.cut())))) {
                throw new IllegalArgumentException("Calculation predecessor missing, stale or unordered");
            }
            if (claim!=null) lockClaim(claim);
            jdbc.update("INSERT INTO " + prefix + """
                    calculation_revision(id,series_key,family,subject,variant,market_cut,input_cut,predecessor,
                        input_ids,input_sha256,payload,payload_sha256,retain_until,dispatch_kind,dispatch_grant_id,
                        dispatch_variant,dispatch_market_cut,dispatch_source_id,dispatch_generation)
                    VALUES (?,?,?,?,?,?,?,?,?::jsonb,?,?::jsonb,?,?,?,?,?,?,?,?)
                    """,id,series,draft.family(),draft.subject(),draft.variant(),sql(draft.marketCut()),sql(draft.inputCut()),
                    predecessor,inputs,provenance,payload,content,sql(draft.retainUntil()),claim==null?null:claim.kind(),grant,
                    claim==null?null:claim.variant(),claim==null?null:sql(claim.market()),
                    claim==null?null:claim.source(),claim==null?null:claim.generation());
            return id;
        });
    }

    private record Existing(String content,boolean usable) {}

    private boolean sameResult(UUID id,String payload) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT "
                +"(payload #- '{cut,knowledge}' #- '{query,cut,knowledge}' #- '{result,cut,knowledge}') = "
                +"(?::jsonb #- '{cut,knowledge}' #- '{query,cut,knowledge}' #- '{result,cut,knowledge}') FROM "
                +prefix+"calculation_revision WHERE id=?",Boolean.class,payload,id));
    }

    private record HeldClaim(UUID grant,CalculationDispatch.Repair repair) {}

    private HeldClaim lockClaim(CalculationDispatch.Work work) {
        var eligible=jdbc.query("""
                SELECT w.generation,w.repair_generation,w.repair_grant_id,w.lease_grant_id,
                    w.repair_before,w.repair_market,w.repair_variant FROM
                %1$scalculation_work w WHERE kind=? AND subject=? AND variant=? AND market_cut=? AND source_id=?
                    AND fence=? AND generation=? AND terminal IS NULL
                    AND lease_until>clock_timestamp() AND retain_until>clock_timestamp()
                    AND EXISTS (SELECT 1 FROM %1$scalculation_dispatch_grant g WHERE g.kind=w.kind
                        AND g.grant_id=w.lease_grant_id AND g.until_at>clock_timestamp() FOR SHARE)
                FOR UPDATE OF w
                """.formatted(prefix),(rs,i)->new HeldClaim(rs.getObject("lease_grant_id",UUID.class),CalculationDispatch.currentRepair(rs)),work.kind(),work.subject(),work.variant(),sql(work.market()),work.source(),
                work.fence(),work.generation());
        if (eligible.isEmpty()) throw new CalculationDispatch.ClaimLost();
        return eligible.getFirst();
    }

    public CalculationDispatch.Repair beginRepair(CalculationDispatch.Work claim,String family) {
        return tx.execute(ignored -> {
            var held=lockClaim(claim);
            if (held.repair()!=null) return held.repair();
            // A witness transaction with an earlier timestamp must commit before the population is frozen.
            lockWitness(family);
            var before=databaseNow();
            jdbc.update("UPDATE "+prefix+"""
                    calculation_work SET repair_generation=generation,repair_grant_id=?,repair_before=?,repair_market=NULL,
                        repair_variant=NULL,repaired_count=0,unavailable_count=0
                    WHERE kind=? AND subject=? AND variant=? AND market_cut=?
                    """,held.grant(),sql(before),claim.kind(),claim.subject(),claim.variant(),sql(claim.market()));
            return new CalculationDispatch.Repair(before,null);
        });
    }

    private void lockWitness(String family) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},prefix+"calculation-witness/"+family);
    }

    public int witness(String family) {
        return witness(family,null);
    }

    public void witnessRevision(String family,UUID revision) {
        witness(family,revision);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT known_at IS NOT NULL FROM "+prefix+
                "calculation_revision WHERE family=? AND id=?",Boolean.class,family,revision))) {
            throw new CalculationDispatch.PublicationPending();
        }
    }

    private int witness(String family,UUID exact) {
        return tx.execute(ignored -> {
            lockWitness(family);
            return jdbc.queryForObject("""
                    WITH ready AS (
                        SELECT candidate.id,
                          %1$sanalytical_evidence_withdrawn(candidate.input_ids,candidate.input_cut,clock_timestamp()) AS withdrawn
                        FROM %1$scalculation_revision candidate
                        WHERE candidate.family=? AND candidate.known_at IS NULL
                          AND candidate.retain_until>clock_timestamp() AND candidate.publication_abandoned_at IS NULL
                          AND candidate.invalidated_at IS NULL %2$s
                          AND (candidate.dispatch_kind IS NULL OR EXISTS (SELECT 1 FROM %1$scalculation_dispatch_grant g
                            WHERE g.kind=candidate.dispatch_kind AND g.grant_id=candidate.dispatch_grant_id
                                AND g.until_at>clock_timestamp() FOR SHARE))
                          AND (candidate.predecessor IS NULL OR EXISTS (SELECT 1 FROM %1$scalculation_revision prior
                            WHERE prior.id=candidate.predecessor AND prior.known_at IS NOT NULL))
                        ORDER BY candidate.input_cut,candidate.id LIMIT 256 FOR UPDATE OF candidate SKIP LOCKED
                    ), applied AS (
                        UPDATE %1$scalculation_revision r SET
                            known_at=CASE WHEN NOT ready.withdrawn THEN clock_timestamp() END,
                            invalidated_at=CASE WHEN ready.withdrawn THEN clock_timestamp() END,
                            publication_abandoned_at=CASE WHEN ready.withdrawn AND r.dispatch_kind IS NOT NULL
                                THEN clock_timestamp() END
                        FROM ready WHERE r.id=ready.id RETURNING r.known_at)
                    SELECT count(known_at)::integer FROM applied
                    """.formatted(prefix,exact==null?"":"AND candidate.id=?"),Integer.class,
                    exact==null?new Object[]{family}:new Object[]{family,exact});
        });
    }

    public void invalidate(String family,UUID subject,CalculationDispatch.Cursor target,Instant observed,
                           CalculationDispatch.Work claim) {
        tx.executeWithoutResult(ignored -> {
            lockClaim(claim);
            jdbc.update("UPDATE "+prefix+"""
                    calculation_revision r SET invalidated_at=LEAST(clock_timestamp(),r.invalidated_at),
                        publication_abandoned_at=CASE WHEN r.known_at IS NULL AND r.dispatch_kind IS NOT NULL
                            THEN LEAST(clock_timestamp(),r.publication_abandoned_at) ELSE r.publication_abandoned_at END
                    WHERE r.id=(SELECT id FROM %1$scalculation_revision
                        WHERE family=? AND subject=? AND variant=? AND market_cut=? AND input_cut<?
                        ORDER BY input_cut DESC LIMIT 1)
                    """.formatted(prefix),family,subject,target.variant(),sql(target.market()),sql(observed));
        });
    }

    public record CompanyCut(String variant,Instant market) {}

    public List<CompanyCut> companyCuts(String family,UUID subject,String variantPrefix,Instant market,Instant knowledge,int limit) {
        return jdbc.query("""
                SELECT variant,market_cut FROM %1$scalculation_revision
                WHERE family=? AND subject=? AND variant LIKE ? AND market_cut<=? AND known_at<?
                    AND retain_until>clock_timestamp()
                GROUP BY variant,market_cut ORDER BY market_cut DESC,variant LIMIT ?
                """.formatted(prefix),(rs,i)->new CompanyCut(rs.getString(1),
                instant(rs.getObject(2,OffsetDateTime.class))),family,subject,variantPrefix+"%",sql(market),sql(knowledge),limit);
    }

    public Revision read(String family,UUID subject,String variant,Instant marketCut,Instant knownBefore) {
        if (!ReferenceFormat.instant(knownBefore) || knownBefore.isAfter(databaseNow())) {
            throw new IllegalArgumentException("Invalid knowledge cut");
        }
        return jdbc.query("""
                SELECT * FROM (SELECT * FROM %1$scalculation_revision
                    WHERE family=? AND subject=? AND variant=? AND market_cut=? AND known_at<?
                    ORDER BY input_cut DESC LIMIT 1) head
                WHERE head.retain_until>clock_timestamp()
                  AND (head.invalidated_at IS NULL OR head.invalidated_at>=?)
                  AND NOT %1$sanalytical_evidence_withdrawn(head.input_ids,head.input_cut,?)
                  AND NOT EXISTS (
                    SELECT 1 FROM %1$smarket_outbox x JOIN %1$smarket_observation o
                        ON o.id=x.id AND o.received_at=x.received_at
                    WHERE head.family='technical' AND split_part(head.variant,'/',2)='LIVE_SNAPSHOT_BAR'
                      AND x.scope='SYNTHETIC' AND NOT x.live_calculation_checked
                      AND x.durable_seen_at>=head.input_cut AND x.durable_seen_at<?
                      AND o.body#>>'{instrument,listingId}'=head.subject::text
                      AND o.exchange_at<head.market_cut
                      AND o.exchange_at>=((split_part(head.variant,'/',3)||'T00:00:00+05:30')::timestamptz)
                      AND o.retain_until>clock_timestamp()
                      AND o.body#>>'{session,phase}' IN ('CONTINUOUS','SPECIAL_CONTINUOUS'))
                  AND NOT EXISTS (
                    SELECT 1 FROM %1$scalculation_work w
                    WHERE w.subject=head.subject AND w.retain_until>clock_timestamp()
                      AND w.generation_seen_at>=head.input_cut AND w.generation_seen_at<?
                      AND (
                        (head.family='technical' AND (
                            (w.kind='LIVE' AND w.market_cut<=head.market_cut
                              AND split_part(head.variant,'/',2)='LIVE_SNAPSHOT_BAR'
                              AND (split_part(head.variant,'/',1)='SESSION_RV_RATIO' OR split_part(head.variant,'/',1)=CASE w.variant
                                WHEN '1' THEN 'MINUTE' WHEN '5' THEN 'FIVE_MINUTES' WHEN '15' THEN 'FIFTEEN_MINUTES' END))
                            OR (w.kind='HISTORY' AND split_part(head.variant,'/',2)='HISTORICAL_PROXY'
                              AND (w.variant=split_part(head.variant,'/',1) OR split_part(head.variant,'/',1)='SESSION_RV_RATIO')
                              AND (w.dirty_from<=head.market_cut OR EXISTS (
                                SELECT 1 FROM %1$shistory_revision h WHERE h.result_id=w.source_id
                                  AND h.listing_id=head.subject AND h.bucket_to<=head.market_cut
                                  AND h.trade_date::text>=split_part(head.variant,'/',3))))))
                        OR (head.family='fundamental' AND (
                            (w.kind='PRICE' AND w.market_cut=head.market_cut AND w.variant=head.payload#>>'{query,listing}')
                            OR (w.kind='FINANCIAL' AND EXISTS (SELECT 1 FROM %1$sfinancial_filing f WHERE f.id=w.source_id
                                 AND f.context=head.payload#>'{query,context}'
                                 AND f.period_end::text<=head.payload#>>'{query,end}'))))))
                """.formatted(prefix),(rs,i) -> new Revision(rs.getObject("id",UUID.class),rs.getObject("predecessor",UUID.class),
                instant(rs.getObject("market_cut",OffsetDateTime.class)),instant(rs.getObject("input_cut",OffsetDateTime.class)),
                instant(rs.getObject("known_at",OffsetDateTime.class)),rs.getString("payload"),rs.getString("input_ids")),
                family,subject,variant,sql(marketCut),sql(knownBefore),sql(knownBefore),sql(knownBefore),sql(knownBefore),sql(knownBefore)).stream().findFirst().orElse(null);
    }

    public record Impact(UUID id, UUID subject, Instant marketCut, String payload) {}

    public List<Impact> impacted(String family,String sourceRevision,int limit) {
        if (sourceRevision==null||sourceRevision.isBlank()||sourceRevision.length()>200||limit<1||limit>100
                ||"technical".equals(family)&&sourceRevision.startsWith("live/")
                    &&!sourceRevision.startsWith("live/SYNTHETIC/CASH_RAW/")) {
            throw new IllegalArgumentException("Invalid calculation repair scope");
        }
        return jdbc.query("SELECT r.id,r.subject,r.market_cut,r.payload FROM " + prefix + """
                calculation_revision r WHERE r.family=? AND r.known_at IS NOT NULL AND r.retain_until>clock_timestamp()
                  AND r.variant NOT LIKE 'SESSION_RV_RATIO/%' AND r.input_ids @> ?::jsonb AND NOT EXISTS (SELECT 1 FROM
                """ + prefix + """
                calculation_revision newer WHERE newer.predecessor=r.id AND newer.publication_abandoned_at IS NULL)
                ORDER BY r.market_cut,r.id LIMIT ?
                """,(rs,i) -> new Impact(rs.getObject("id",UUID.class),rs.getObject("subject",UUID.class),
                instant(rs.getObject("market_cut",OffsetDateTime.class)),rs.getString("payload")),family,
                json.writeValueAsString(List.of(sourceRevision)),limit);
    }

    public record RepairTarget(CalculationDispatch.Cursor cursor,String payload) {}

    public List<RepairTarget> financialRepairs(UUID subject,Object context,java.time.LocalDate changedPeriod,
                                               CalculationDispatch.Repair sweep,int limit) {
        var cursor=sweep.cursor();
        return jdbc.query("SELECT DISTINCT ON (market_cut,variant) market_cut,variant,payload FROM "+prefix+"""
                calculation_revision WHERE family='fundamental' AND subject=? AND known_at<?
                  AND payload IS NOT NULL AND retain_until>clock_timestamp()
                  AND payload#>'{query,context}'=?::jsonb AND payload#>>'{query,end}'>=?
                  AND (market_cut,variant)>(COALESCE(?::timestamptz,'-infinity'),?)
                ORDER BY market_cut,variant,input_cut DESC LIMIT ?
                """,(rs,i)->new RepairTarget(new CalculationDispatch.Cursor(
                        instant(rs.getObject("market_cut",OffsetDateTime.class)),rs.getString("variant")),rs.getString("payload")),
                subject,sql(sweep.before()),json.writeValueAsString(context),changedPeriod.toString(),
                cursor==null?null:sql(cursor.market()),cursor==null?"":cursor.variant(),limit);
    }

    public record TechnicalRepair(CalculationDispatch.Cursor cursor,java.time.LocalDate historyFrom) {}

    public List<TechnicalRepair> technicalRepairs(UUID subject,String interval,String source,String policy,
                                                 java.time.LocalDate changedDate,Instant from,
                                                 CalculationDispatch.Repair sweep,int limit) {
        return technicalRepairs(subject,interval,source,policy,changedDate,changedDate,from,false,sweep,limit);
    }

    public List<TechnicalRepair> technicalRepairs(UUID subject,String interval,String source,String policy,
                                                 java.time.LocalDate firstDay,java.time.LocalDate lastDay,Instant from,
                                                 boolean ratios,CalculationDispatch.Repair sweep,int limit) {
        var cursor=sweep.cursor();
        return jdbc.query("SELECT DISTINCT market_cut,variant,split_part(variant,'/',3) AS history_from FROM " + prefix + """
                calculation_revision WHERE family='technical' AND subject=?
                AND market_cut>=? AND known_at<? AND retain_until>clock_timestamp()
                AND split_part(variant,'/',2)=? AND split_part(variant,'/',4)=?
                AND ((split_part(variant,'/',1)=? AND split_part(variant,'/',3)<=?)
                  OR (? AND split_part(variant,'/',1)='SESSION_RV_RATIO' AND split_part(variant,'/',3) BETWEEN ? AND ?))
                AND (market_cut,variant)>(COALESCE(?::timestamptz,'-infinity'),?)
                ORDER BY market_cut,variant LIMIT ?
                """,(rs,i)->new TechnicalRepair(new CalculationDispatch.Cursor(
                        instant(rs.getObject(1,OffsetDateTime.class)),rs.getString(2)),
                java.time.LocalDate.parse(rs.getString(3))),subject,sql(from),sql(sweep.before()),source,policy,interval,
                lastDay.toString(),ratios,firstDay.toString(),lastDay.toString(),
                cursor==null?null:sql(cursor.market()),cursor==null?"":cursor.variant(),limit);
    }

    public int removeExpiredPayloads(String family) {
        return jdbc.update("WITH expired AS (SELECT id FROM " + prefix + """
                calculation_revision WHERE family=? AND retain_until<=clock_timestamp() AND payload IS NOT NULL
                ORDER BY retain_until,id LIMIT 256 FOR UPDATE SKIP LOCKED)
                UPDATE
                """ + prefix + """
                calculation_revision r SET payload=NULL,input_ids=NULL FROM expired WHERE r.id=expired.id
                """,family);
    }

    public Instant databaseNow() {
        return instant(jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class));
    }

    public static OffsetDateTime sql(Instant value) { return value.atOffset(ZoneOffset.UTC); }
    public static Instant instant(OffsetDateTime value) { return value.toInstant(); }
    private record Head(UUID id,Instant cut,String inputSha,Instant retainUntil,boolean invalidated,boolean witnessed,UUID grant) {}
}
