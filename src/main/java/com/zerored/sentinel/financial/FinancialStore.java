package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.intelligence.CalculationLedger.*;

@Repository
@DependsOnDatabaseInitialization
public class FinancialStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String prefix;
    private final tools.jackson.databind.json.JsonMapper json=ReferenceFormat.mapper();

    record Admission(UUID id,String status) {}
    private record Head(UUID id,int version,String checksum,Instant available) {}
    private record Prior(UUID id,Input value) {}
    private static final class Accumulator {
        final Map<Code,Fact> values=new EnumMap<>(Code.class);
        final List<Fact> segments=new ArrayList<>();
    }

    public FinancialStore(JdbcTemplate jdbc,PlatformTransactionManager manager,SentinelSettings settings) {
        this.jdbc=jdbc; prefix=settings.storage().schema()+"."; tx=new TransactionTemplate(manager);tx.setTimeout(20);
    }

    Admission submit(byte[] content,Instant expiry,java.util.function.Consumer<Filing> authority) {
        if (content==null||content.length==0||content.length>524_288) throw new IllegalArgumentException("Filing size unqualified");
        String checksum=MarketNormalizer.digest(content);
        try {
            var filing=json.readValue(content,Filing.class);
            if(filing==null)throw new IllegalArgumentException("Filing missing");
            authority.accept(filing);
            return append(filing,checksum,expiry);
        } catch(IllegalArgumentException|tools.jackson.core.JacksonException rejected) {
            jdbc.update("INSERT INTO "+prefix+"financial_import_audit(checksum,disposition,reason) VALUES (?,'REJECTED','INVALID_OR_CONFLICTING_FILING')",
                    checksum);
            throw new IllegalArgumentException("Filing rejected");
        }
    }

    private Admission append(Filing filing,String checksum,Instant expiry) {
        Context context=filing.context();
        String key=MarketNormalizer.digest(json.writeValueAsBytes(List.of(filing.source(),context,filing.period())));
        UUID id=stable(key+"/"+filing.version());
        return tx.execute(ignored->{
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},prefix+"financial/"+key);
            var same=jdbc.query("SELECT checksum FROM "+prefix+"financial_filing WHERE id=?",(rs,i)->rs.getString(1),id);
            if(!same.isEmpty()) {
                if(!checksum.equals(same.getFirst()))throw new IllegalArgumentException("Conflicting filing version");
                audit(checksum,id,"REPLAY");
                return new Admission(id,"REPLAY");
            }
            var heads=jdbc.query("SELECT id,version,checksum,available_upper FROM "+prefix+"""
                    financial_filing WHERE series_key=? ORDER BY version DESC LIMIT 1
                    """,(rs,i)->new Head(rs.getObject(1,UUID.class),rs.getInt(2),rs.getString(3),optional(rs.getObject(4,OffsetDateTime.class))),key);
            Head head=heads.isEmpty()?null:heads.getFirst();
            if(head==null&&filing.version()!=1||head!=null&&(!head.id().equals(filing.predecessor())||head.version()+1!=filing.version()
                    ||head.available()!=null&&(filing.availableUpper()==null||filing.availableUpper().isBefore(head.available())))) {
                throw new IllegalArgumentException("Missing or inconsistent filing predecessor");
            }
            var received=dbNow();
            if(expiry==null||!expiry.isAfter(received)
                    ||filing.availableUpper()!=null&&(filing.availableUpper().isAfter(received)
                    ||LocalDate.ofInstant(filing.availableUpper(),com.zerored.sentinel.history.History.EXCHANGE_ZONE)
                        .isBefore(filing.period().endExclusive().minusDays(1)))) throw new IllegalArgumentException("Filing clock or right invalid");
            var prior=new HashMap<String,Prior>();
            jdbc.query("SELECT DISTINCT ON (v.fact_key) v.id,v.fact_key,v.original FROM "+prefix+"""
                    financial_fact v JOIN
                    """+prefix+"""
                    financial_filing f ON f.id=v.filing_id WHERE f.series_key=? ORDER BY v.fact_key,f.version DESC
                    """,rs->{
                String value=rs.getString(3);
                prior.put(rs.getString(2),new Prior(rs.getObject(1,UUID.class),value==null?null:json.readValue(value,Input.class)));
            },key);
            var updated=new HashMap<String,Input>();
            prior.forEach((k,v)->{if(v.value()!=null)updated.put(k,v.value());});
            for(var next:filing.facts()) {
                if(next.withdrawn()&&!prior.containsKey(next.key()))throw new IllegalArgumentException("Cannot withdraw a missing fact");
                updated.put(next.key(),next);
            }
            reconcile(context,updated);
            jdbc.update("INSERT INTO "+prefix+"""
                    financial_filing(id,series_key,issuer,source,document,period_end,accounting_scope,version,predecessor,
                      checksum,context,period,audit_status,publication_date,announcement_upper,available_upper,received_at,retain_until)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?,?)
                    """,id,key,context.issuer(),filing.source(),filing.document(),filing.period().endExclusive(),context.scope().name(),
                    filing.version(),filing.predecessor(),checksum,json.writeValueAsString(context),json.writeValueAsString(filing.period()),
                    filing.audit().name(),filing.publicationDate(),nullable(filing.announcementUpper()),nullable(filing.availableUpper()),
                    sql(received),sql(expiry));
            var batch=new ArrayList<Object[]>();
            for(var value:filing.facts()) {
                var predecessor=prior.get(value.key());
                batch.add(new Object[]{stable(id+"/"+value.key()),id,value.key(),predecessor==null?null:predecessor.id(),
                        json.writeValueAsString(value),value.normalized(context)});
            }
            jdbc.batchUpdate("INSERT INTO "+prefix+"""
                    financial_fact(id,filing_id,fact_key,predecessor,original,normalized) VALUES (?,?,?,?,?::jsonb,?)
                    """,batch);
            audit(checksum,id,"ADMITTED");
            return new Admission(id,"ADMITTED");
        });
    }

    private void audit(String checksum,UUID filing,String disposition) {
        jdbc.update("INSERT INTO "+prefix+"financial_import_audit(checksum,filing_id,disposition) VALUES (?,?,?)",
                checksum,filing,disposition);
    }

    static void reconcile(Context context,Map<String,Input> candidates) {
        var a=candidates.get("ASSETS/");var l=candidates.get("LIABILITIES/");var e=candidates.get("EQUITY/");
        if(a==null||l==null||e==null||a.normalized(context)==null||l.normalized(context)==null||e.normalized(context)==null)return;
        var error=a.normalized(context).subtract(l.normalized(context)).subtract(e.normalized(context)).abs();
        if(error.compareTo(a.halfUnit().add(l.halfUnit()).add(e.halfUnit()))>0) {
            throw new IllegalArgumentException("Assets do not reconcile to liabilities plus equity");
        }
    }

    public int witness() {
        return tx.execute(ignored->jdbc.update("WITH next AS (SELECT candidate.id FROM "+prefix+"""
                financial_filing candidate WHERE candidate.known_at IS NULL AND candidate.retain_until>clock_timestamp()
                AND (candidate.predecessor IS NULL OR EXISTS (SELECT 1 FROM
                """+prefix+"""
                financial_filing prior WHERE prior.id=candidate.predecessor AND prior.known_at IS NOT NULL))
                ORDER BY candidate.received_at,candidate.id LIMIT 256 FOR UPDATE OF candidate SKIP LOCKED)
                UPDATE
                """+prefix+"""
                financial_filing f SET known_at=clock_timestamp() FROM next WHERE f.id=next.id
                """));
    }

    int reconcileCalculationObligations(String source) {
        if(source==null||!source.startsWith("synthetic-"))throw new IllegalArgumentException("Invalid reconciliation source");
        return jdbc.update("""
                WITH health AS MATERIALIZED (
                    SELECT clock_timestamp() AS observed
                    FROM %1$scalculation_dispatch_grant WHERE kind='FINANCIAL' AND until_at>clock_timestamp() FOR SHARE
                ), pending AS MATERIALIZED (
                    SELECT f.id,f.issuer,f.series_key,f.available_upper,f.retain_until,f.version
                    FROM %1$sfinancial_filing f CROSS JOIN health
                    WHERE f.source=? AND f.known_at IS NOT NULL AND f.calculation_considered_at IS NULL
                      AND f.calculation_enqueued_at IS NULL
                    ORDER BY f.known_at,f.id LIMIT 32 FOR UPDATE OF f SKIP LOCKED
                ), newest AS (
                    SELECT DISTINCT ON (issuer,series_key,available_upper) *
                    FROM pending CROSS JOIN health WHERE retain_until>health.observed AND available_upper IS NOT NULL
                    ORDER BY issuer,series_key,available_upper,version DESC
                ), queued AS (
                    INSERT INTO %1$scalculation_work AS work(kind,subject,variant,market_cut,source_id,retain_until,available_at)
                    SELECT 'FINANCIAL',f.issuer,f.series_key,f.available_upper,f.id,f.retain_until,health.observed
                    FROM newest f CROSS JOIN health
                    ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE SET source_id=EXCLUDED.source_id,
                        generation=work.generation+1,generation_seen_at=EXCLUDED.generation_seen_at,
                        retain_until=EXCLUDED.retain_until,available_at=EXCLUDED.available_at,attempts=0,terminal=NULL
                    WHERE (SELECT version FROM %1$sfinancial_filing WHERE id=work.source_id)
                        < (SELECT version FROM %1$sfinancial_filing WHERE id=EXCLUDED.source_id)
                    RETURNING source_id
                )
                UPDATE %1$sfinancial_filing f SET calculation_considered_at=health.observed,
                    calculation_enqueued_at=CASE WHEN f.retain_until>health.observed AND f.available_upper IS NOT NULL
                        THEN health.observed ELSE NULL END,
                    calculation_disposition=CASE WHEN f.retain_until<=health.observed THEN 'EXPIRED'
                        WHEN f.available_upper IS NULL THEN 'UNQUALIFIED'
                        WHEN EXISTS (SELECT 1 FROM queued q WHERE q.source_id=f.id) THEN 'QUEUED' ELSE 'COALESCED' END
                FROM pending CROSS JOIN health WHERE f.id=pending.id
                """.formatted(prefix),source);
    }

    record OperationalPeriod(Context context, LocalDate end) {}

    OperationalPeriod filingPeriod(UUID id,String source) {
        return jdbc.query("SELECT context,period_end FROM "+prefix+"""
                financial_filing WHERE id=? AND source=? AND known_at IS NOT NULL AND retain_until>clock_timestamp()
                """,(rs,i)->new OperationalPeriod(json.readValue(rs.getString(1),Context.class),
                rs.getObject(2,LocalDate.class)),id,source).stream().findFirst().orElse(null);
    }

    List<OperationalPeriod> latestPeriods(UUID issuer,String source,Cut cut) {
        var day=LocalDate.ofInstant(cut.market(),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
        return jdbc.query("SELECT DISTINCT ON (context) context,period_end FROM "+prefix+"""
                financial_filing WHERE issuer=? AND source=? AND period_end<=? AND available_upper<?
                    AND known_at<? AND retain_until>clock_timestamp()
                ORDER BY context,period_end DESC LIMIT 9
                """,(rs,i)->new OperationalPeriod(json.readValue(rs.getString(1),Context.class),
                rs.getObject(2,LocalDate.class)),issuer,source,day,sql(cut.market()),sql(cut.knowledge()));
    }

    public List<Statement> statements(UUID issuer,String source,Context expected,Cut cut) {
        if(cut.knowledge().isAfter(dbNow()))throw new IllegalArgumentException("Future financial cut");
        var group=new LinkedHashMap<Period,Accumulator>();
        var rows=jdbc.query(selectedFacts("*"),(rs,i)->Map.entry(json.readValue(rs.getString("period"),Period.class),
                new Fact(rs.getObject("id",UUID.class),rs.getObject("predecessor",UUID.class),rs.getObject("filing_id",UUID.class),
                    json.readValue(rs.getString("original"),Input.class),rs.getBigDecimal("normalized"),instant(rs.getObject("available_upper",OffsetDateTime.class)),
                    instant(rs.getObject("received_at",OffsetDateTime.class)),instant(rs.getObject("known_at",OffsetDateTime.class)),
                    rs.getString("document"),instant(rs.getObject("retain_until",OffsetDateTime.class)))),
                selectionArguments(issuer,source,expected,cut));
        if(rows.size()>10_000)throw new IllegalArgumentException("Financial source population exceeds bounded result");
        for(var row:rows) {
            var mapped=group.computeIfAbsent(row.getKey(),ignored->new Accumulator());
            var fact=row.getValue();
            if(fact.input().segment()==null) {
                if(mapped.values.putIfAbsent(fact.input().code(),fact)!=null)throw new IllegalArgumentException("Conflicting fact selection");
            } else mapped.segments.add(fact);
        }
        return group.entrySet().stream().map(row->new Statement(expected,row.getKey(),row.getValue().values,row.getValue().segments))
                .sorted(java.util.Comparator.comparing((Statement s)->s.period().endExclusive()).thenComparing(s->s.period().kind())).toList();
    }

    record Selection(UUID id,Instant retainedUntil) {}

    List<Selection> selectedRevisions(UUID issuer,String source,Context expected,Cut cut) {
        if(cut.knowledge().isAfter(dbNow()))throw new IllegalArgumentException("Future financial cut");
        return jdbc.query(selectedFacts("id,retain_until"),(rs,i) -> new Selection(rs.getObject(1,UUID.class),
                instant(rs.getObject(2,OffsetDateTime.class))),selectionArguments(issuer,source,expected,cut));
    }

    private Object[] selectionArguments(UUID issuer,String source,Context expected,Cut cut) {
        LocalDate day=LocalDate.ofInstant(cut.market(),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
        return new Object[]{issuer,source,expected.scope().name(),json.writeValueAsString(expected),day.minusYears(5),day,
                sql(cut.knowledge()),sql(cut.market()),sql(cut.knowledge()),sql(cut.market())};
    }

    private String selectedFacts(String projection) {
        return """
                SELECT %2$s FROM (
                    SELECT DISTINCT ON (f.series_key,v.fact_key) f.period,f.document,f.context,f.available_upper,
                        f.received_at,f.known_at,f.retain_until,v.id,v.filing_id,v.predecessor,v.original,v.normalized
                    FROM %1$sfinancial_filing f JOIN %1$sfinancial_fact v ON f.id=v.filing_id
                    WHERE f.issuer=? AND f.source=? AND f.accounting_scope=? AND f.context=?::jsonb
                      AND f.period_end>=? AND f.period_end<=? AND f.known_at<?
                      AND (f.available_upper<? OR (f.available_upper<? AND EXISTS (
                          SELECT 1 FROM %1$sfinancial_filing earlier JOIN %1$sfinancial_fact v0 ON v0.filing_id=earlier.id
                          WHERE earlier.series_key=f.series_key AND earlier.version<f.version AND v0.fact_key=v.fact_key
                            AND earlier.available_upper<? AND earlier.known_at<f.known_at)))
                    ORDER BY f.series_key,v.fact_key,f.version DESC
                ) visible WHERE retain_until>clock_timestamp() AND original IS NOT NULL LIMIT 10001
                """.formatted(prefix,projection);
    }

    record ExpectationInput(Context context,Period period,Input estimate,Instant publishedUpper) {
        ExpectationInput {
            if (context==null||period==null||estimate==null||estimate.code()!=Code.ORDINARY_PARENT_EARNINGS
                    ||estimate.segment()!=null||estimate.withdrawn()||estimate.normalized(context)==null
                    ||!ReferenceFormat.instant(publishedUpper)) throw new IllegalArgumentException("Invalid earnings expectation");
        }
    }

    UUID submitExpectation(String source, ExpectationInput request, Instant retainUntil) {
        var hash=MarketNormalizer.digest(json.writeValueAsBytes(List.of(source,request.context(),request.period(),
                request.estimate().definition(),request.publishedUpper())));
        var id=stable("financial-expectation/"+hash);
        var value=request.estimate().normalized(request.context());
        return tx.execute(ignored->{
            var received=dbNow();
            if (request.publishedUpper().isAfter(received)||!retainUntil.isAfter(received)) {
                throw new IllegalArgumentException("Expectation outside qualified time or retention");
            }
            int inserted=jdbc.update("""
                    INSERT INTO %1$sfinancial_expectation(id,source,issuer,context,period,definition,published_upper,
                        received_at,retain_until,estimate)
                    VALUES (?,?,?,?::jsonb,?::jsonb,?,?,?,?,?) ON CONFLICT (id) DO NOTHING
                    """.formatted(prefix),id,source,request.context().issuer(),json.writeValueAsString(request.context()),
                    json.writeValueAsString(request.period()),request.estimate().definition(),sql(request.publishedUpper()),
                    sql(received),sql(retainUntil),value);
            if (inserted==0&&!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT estimate=? AND withdrawn_at IS NULL AND retain_until>clock_timestamp()
                    FROM %1$sfinancial_expectation WHERE id=?
                    """.formatted(prefix),Boolean.class,value,id))) throw new IllegalArgumentException("Conflicting or withdrawn expectation");
            return id;
        });
    }

    int witnessExpectations() {
        return jdbc.update("""
                WITH pending AS (SELECT id FROM %1$sfinancial_expectation
                    WHERE known_at IS NULL AND withdrawn_at IS NULL AND retain_until>clock_timestamp()
                    ORDER BY received_at,id LIMIT 64 FOR UPDATE SKIP LOCKED)
                UPDATE %1$sfinancial_expectation e SET known_at=clock_timestamp() FROM pending WHERE e.id=pending.id
                """.formatted(prefix));
    }

    boolean withdrawExpectation(String source, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                WITH revoked AS (
                    UPDATE %1$sfinancial_expectation SET withdrawn_at=clock_timestamp()
                    WHERE id=? AND source=? AND withdrawn_at IS NULL AND retain_until>clock_timestamp()
                    RETURNING id,withdrawn_at
                ), invalidated AS (
                    UPDATE %1$scalculation_revision r SET invalidated_at=revoked.withdrawn_at,
                        publication_abandoned_at=CASE WHEN r.known_at IS NULL AND r.dispatch_kind IS NOT NULL
                            THEN revoked.withdrawn_at ELSE r.publication_abandoned_at END
                    FROM revoked WHERE r.family='fundamental' AND r.invalidated_at IS NULL
                        AND r.input_ids @> jsonb_build_array('expectation/'||revoked.id::text)
                )
                SELECT EXISTS(SELECT 1 FROM revoked)
                """.formatted(prefix),Boolean.class,id,source));
    }

    record SurpriseEvidence(FinancialMath.Surprise value, UUID firstFiling, Instant retainUntil) {}

    SurpriseEvidence earningsSurprise(String source, Fact actual, Context context, Cut cut) {
        if(actual==null) return null;
        record First(UUID id,Period period,Instant release,Instant retention) {}
        var first=jdbc.query("""
                SELECT f.id,f.period,f.available_upper,f.retain_until
                FROM %1$sfinancial_filing submission JOIN %1$sfinancial_fact current_fact ON current_fact.filing_id=submission.id
                JOIN %1$sfinancial_filing f ON f.series_key=submission.series_key
                JOIN %1$sfinancial_fact fact ON fact.filing_id=f.id AND fact.fact_key=current_fact.fact_key
                WHERE current_fact.id=? AND submission.source=? AND f.known_at<?
                ORDER BY f.version LIMIT 1
                """.formatted(prefix),(rs,i)->new First(rs.getObject(1,UUID.class),json.readValue(rs.getString(2),Period.class),
                optional(rs.getObject(3,OffsetDateTime.class)),instant(rs.getObject(4,OffsetDateTime.class))),
                actual.id(),source,sql(cut.knowledge())).stream().findFirst().orElse(null);
        if(first==null||first.release()==null||!first.retention().isAfter(dbNow()))return null;
        var expectation=jdbc.query("""
                SELECT * FROM (
                    SELECT e.id,e.estimate,e.published_upper,e.known_at,e.retain_until,e.withdrawn_at
                    FROM %1$sfinancial_expectation e WHERE e.source=? AND e.issuer=? AND e.context=?::jsonb
                      AND e.period=?::jsonb AND e.definition=? AND e.published_upper<? AND e.known_at<?
                    ORDER BY e.published_upper DESC,e.known_at DESC,e.id LIMIT 1
                ) head WHERE head.estimate IS NOT NULL AND head.withdrawn_at IS NULL AND head.retain_until>clock_timestamp()
                """.formatted(prefix),(rs,i)->new FinancialMath.QualifiedExpectation(
                    new FinancialMath.Expectation(Code.ORDINARY_PARENT_EARNINGS,context,first.period(),rs.getBigDecimal("estimate"),
                        instant(rs.getObject("published_upper",OffsetDateTime.class)),instant(rs.getObject("known_at",OffsetDateTime.class)),
                        rs.getObject("id",UUID.class).toString()),actual.input().definition(),
                    instant(rs.getObject("retain_until",OffsetDateTime.class))),source,context.issuer(),json.writeValueAsString(context),
                json.writeValueAsString(first.period()),actual.input().definition(),sql(first.release()),sql(first.release())).stream().findFirst().orElse(null);
        if(expectation==null)return null;
        var qualified=FinancialMath.qualifiedSurprise(actual,context,first.period(),
                new FinancialMath.InitialRelease(first.release(),first.id().toString()),expectation,cut);
        var retain=first.retention().isBefore(expectation.retainUntil())?first.retention():expectation.retainUntil();
        return new SurpriseEvidence(qualified,first.id(),retain);
    }

    List<ValuationComparisons.Point> priorMultiples(UUID issuer,String variant,UUID authority,
                                                   List<String> actions,Cut cut,int maximum) {
        return jdbc.query("""
                SELECT head.id,head.market_cut,head.known_at,head.retain_until,metric->>'value' AS multiple
                FROM (
                    SELECT DISTINCT ON (r.market_cut) r.* FROM %1$scalculation_revision r
                    WHERE r.family='fundamental' AND r.subject=? AND r.variant=? AND r.market_cut<? AND r.known_at<?
                    ORDER BY r.market_cut DESC,r.input_cut DESC
                ) head
                CROSS JOIN LATERAL jsonb_array_elements(head.payload#>'{result,values}') metric
                WHERE (head.invalidated_at IS NULL OR head.invalidated_at>=?) AND head.retain_until>clock_timestamp()
                  AND NOT %1$sanalytical_evidence_withdrawn(head.input_ids,head.input_cut,?)
                  AND head.payload->>'referenceEdition'=? AND head.payload#>'{result,actionEvidence}'=?::jsonb
                  AND metric#>>'{definition,key}'='pe' AND (metric->>'value')::numeric>0
                  AND NOT EXISTS (
                    SELECT 1 FROM %1$scalculation_work w JOIN %1$sfinancial_filing f ON f.id=w.source_id
                    WHERE w.kind='FINANCIAL' AND w.subject=head.subject AND w.retain_until>clock_timestamp()
                      AND f.context=head.payload#>'{query,context}'
                      AND f.period_end::text<=head.payload#>>'{query,end}'
                      AND w.generation_seen_at>=head.input_cut AND w.generation_seen_at<?)
                ORDER BY head.market_cut DESC LIMIT ?
                """.formatted(prefix),(rs,i)->new ValuationComparisons.Point(issuer,"pe",authority.toString(),
                        rs.getBigDecimal("multiple"),instant(rs.getObject("market_cut",OffsetDateTime.class)),
                        instant(rs.getObject("known_at",OffsetDateTime.class)),instant(rs.getObject("retain_until",OffsetDateTime.class)),
                        rs.getObject("id",UUID.class).toString()),issuer,variant,sql(cut.market()),sql(cut.market()),
                sql(cut.knowledge()),sql(cut.knowledge()),authority.toString(),json.writeValueAsString(actions),sql(cut.knowledge()),maximum);
    }

    public int purgeFixturePayloads() {
        jdbc.update("""
                WITH expired AS(SELECT id FROM %1$sfinancial_expectation WHERE retain_until<=clock_timestamp()
                    AND estimate IS NOT NULL ORDER BY retain_until,id LIMIT 256 FOR UPDATE SKIP LOCKED)
                UPDATE %1$sfinancial_expectation e SET estimate=NULL FROM expired WHERE e.id=expired.id
                """.formatted(prefix));
        return jdbc.update("WITH expired AS (SELECT f.id FROM "+prefix+"""
                financial_fact f JOIN
                """+prefix+"""
                financial_filing p ON p.id=f.filing_id WHERE p.retain_until<=clock_timestamp()
                  AND f.original IS NOT NULL ORDER BY p.retain_until,f.id LIMIT 256 FOR UPDATE OF f SKIP LOCKED)
                UPDATE
                """+prefix+"""
                financial_fact target SET original=NULL,normalized=NULL FROM expired WHERE target.id=expired.id
                """);
    }

    Instant dbNow(){return instant(jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class));}
    private static OffsetDateTime nullable(Instant value){return value==null?null:sql(value);}
    private static Instant optional(OffsetDateTime value){return value==null?null:instant(value);}
    private static UUID stable(String data){return UUID.nameUUIDFromBytes(data.getBytes(StandardCharsets.UTF_8));}
}
