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
        return append(draft,false);
    }

    public UUID appendOperational(Draft draft) {
        return append(draft,true);
    }

    private UUID append(Draft draft,boolean operational) {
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
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> {}, prefix + series);
            Instant now = databaseNow();
            if (draft.inputCut().isAfter(now) || !now.isBefore(draft.retainUntil())) {
                throw new IllegalArgumentException("Calculation cut or retention unavailable");
            }
            var previous = jdbc.query("SELECT payload_sha256 FROM " + prefix + """
                    calculation_revision WHERE id=?
                    """,(rs,i) -> rs.getString(1),id);
            if (!previous.isEmpty()) {
                if (!content.equals(previous.getFirst())) throw new IllegalArgumentException("Calculation identity conflict");
                return id;
            }
            var head = jdbc.query("SELECT id,input_cut,input_sha256,retain_until FROM " + prefix + """
                    calculation_revision WHERE series_key=? ORDER BY input_cut DESC LIMIT 1
                    """,(rs,i) -> new Head(rs.getObject(1,UUID.class),instant(rs.getObject(2,OffsetDateTime.class)),
                    rs.getString(3),instant(rs.getObject(4,OffsetDateTime.class))),series).stream().findFirst().orElse(null);
            if (operational && head != null && (draft.inputCut().isBefore(head.cut())
                    || (provenance.equals(head.inputSha()) && now.isBefore(head.retainUntil())))) return head.id();
            UUID predecessor = operational && head != null ? head.id() : draft.predecessor();
            if ((head == null && predecessor != null)
                    || (head != null && (!head.id().equals(predecessor) || !draft.inputCut().isAfter(head.cut())))) {
                throw new IllegalArgumentException("Calculation predecessor missing, stale or unordered");
            }
            jdbc.update("INSERT INTO " + prefix + """
                    calculation_revision(id,series_key,family,subject,variant,market_cut,input_cut,predecessor,
                        input_ids,input_sha256,payload,payload_sha256,retain_until)
                    VALUES (?,?,?,?,?,?,?,?,?::jsonb,?,?::jsonb,?,?)
                    """,id,series,draft.family(),draft.subject(),draft.variant(),sql(draft.marketCut()),sql(draft.inputCut()),
                    predecessor,inputs,provenance,payload,content,sql(draft.retainUntil()));
            return id;
        });
    }

    public int witness(String family) {
        return tx.execute(ignored -> jdbc.update("WITH ready AS (SELECT candidate.id FROM " + prefix + """
                calculation_revision candidate WHERE candidate.family=? AND candidate.known_at IS NULL
                AND candidate.retain_until>clock_timestamp() AND (candidate.predecessor IS NULL OR EXISTS (SELECT 1 FROM
                """ + prefix + """
                calculation_revision prior WHERE prior.id=candidate.predecessor AND prior.known_at IS NOT NULL))
                ORDER BY candidate.input_cut,candidate.id LIMIT 256 FOR UPDATE OF candidate SKIP LOCKED)
                UPDATE
                """ + prefix + """
                calculation_revision r SET known_at=clock_timestamp() FROM ready WHERE r.id=ready.id
                """,family));
    }

    public Revision read(String family,UUID subject,String variant,Instant marketCut,Instant knownBefore) {
        if (!ReferenceFormat.instant(knownBefore) || knownBefore.isAfter(databaseNow())) {
            throw new IllegalArgumentException("Invalid knowledge cut");
        }
        return jdbc.query("SELECT * FROM (SELECT * FROM " + prefix + """
                calculation_revision WHERE family=? AND subject=? AND variant=? AND market_cut=? AND known_at<?
                ORDER BY input_cut DESC LIMIT 1) head WHERE retain_until>clock_timestamp()
                """,(rs,i) -> new Revision(rs.getObject("id",UUID.class),rs.getObject("predecessor",UUID.class),
                instant(rs.getObject("market_cut",OffsetDateTime.class)),instant(rs.getObject("input_cut",OffsetDateTime.class)),
                instant(rs.getObject("known_at",OffsetDateTime.class)),rs.getString("payload"),rs.getString("input_ids")),
                family,subject,variant,sql(marketCut),sql(knownBefore)).stream().findFirst().orElse(null);
    }

    public record Impact(UUID id, UUID subject, Instant marketCut, String payload) {}

    public List<Impact> impacted(String family,String sourceRevision,int limit) {
        if (sourceRevision==null||sourceRevision.isBlank()||sourceRevision.length()>200||limit<1||limit>100) {
            throw new IllegalArgumentException("Invalid calculation repair scope");
        }
        return jdbc.query("SELECT r.id,r.subject,r.market_cut,r.payload FROM " + prefix + """
                calculation_revision r WHERE r.family=? AND r.known_at IS NOT NULL AND r.retain_until>clock_timestamp()
                  AND r.input_ids @> ?::jsonb AND NOT EXISTS (SELECT 1 FROM
                """ + prefix + """
                calculation_revision newer WHERE newer.predecessor=r.id)
                ORDER BY r.market_cut,r.id LIMIT ?
                """,(rs,i) -> new Impact(rs.getObject("id",UUID.class),rs.getObject("subject",UUID.class),
                instant(rs.getObject("market_cut",OffsetDateTime.class)),rs.getString("payload")),family,
                json.writeValueAsString(List.of(sourceRevision)),limit);
    }

    public List<String> replaySubjects(String family,UUID subject,Instant known,int limit) {
        return jdbc.query("SELECT payload FROM " + prefix + """
                calculation_revision r WHERE r.family=? AND r.subject=? AND r.input_cut<?
                AND r.retain_until>clock_timestamp() AND r.payload IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM
                """ + prefix + """
                calculation_revision newer WHERE newer.predecessor=r.id)
                ORDER BY r.market_cut DESC,r.variant LIMIT ?
                """,(rs,i)->rs.getString(1),family,subject,sql(known),limit);
    }

    public record TechnicalRepair(Instant marketCut, java.time.LocalDate historyFrom) {}

    public List<TechnicalRepair> technicalRepairs(UUID subject,String interval,String source,String policy,
                                                 java.time.LocalDate changedDate,Instant from,Instant until,int limit) {
        return jdbc.query("SELECT DISTINCT market_cut,split_part(variant,'/',3) AS history_from FROM " + prefix + """
                calculation_revision WHERE family='technical' AND subject=?
                AND market_cut>=? AND market_cut<=? AND retain_until>clock_timestamp()
                AND split_part(variant,'/',1)=? AND split_part(variant,'/',2)=?
                AND split_part(variant,'/',3)<=? AND split_part(variant,'/',4)=?
                ORDER BY market_cut,history_from LIMIT ?
                """,(rs,i)->new TechnicalRepair(instant(rs.getObject(1,OffsetDateTime.class)),
                java.time.LocalDate.parse(rs.getString(2))),subject,sql(from),sql(until),interval,source,changedDate.toString(),policy,limit);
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
    private record Head(UUID id,Instant cut,String inputSha,Instant retainUntil) {}
}
