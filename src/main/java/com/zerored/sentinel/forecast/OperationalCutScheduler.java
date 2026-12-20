package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.basket.BasketStore;
import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.intelligence.gmie.ForecastHorizon;
import com.zerored.sentinel.intelligence.gmie.CompanySnapshots;
import com.zerored.sentinel.intelligence.gmie.GmieRuntime;
import org.springframework.beans.factory.ObjectProvider;
import com.zerored.sentinel.intelligence.gmie.GmieProgress;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.technical.TechnicalSettings;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;
import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(name={"sentinel.operational-qualification.enabled","sentinel.basket.enabled"},havingValue="true")
final class OperationalCutScheduler {
    private static final String PREFIX="sentinel.operational-qualification.";
    private record Candidate(UUID id,UUID predecessor,String profile,Instant market,Instant knowledge,Instant witness,Instant expiry) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final BasketStore baskets;
    private final CompanySnapshots snapshots;
    private final ObjectProvider<GmieRuntime> gmie;
    private final GmieProgress clock;
    private final MarketCalendar calendar;
    private final ObjectMapper json=ReferenceFormat.mapper();
    private final String prefix;
    private final UUID approval;
    private final Instant expires;
    private final List<ForecastHorizon> horizons;
    private final MeterRegistry meters;
    private final java.util.concurrent.ScheduledExecutorService polling;

    OperationalCutScheduler(Environment env,SentinelSettings config,TechnicalSettings technical,BasketStore baskets,
                            GmieProgress clock,CompanySnapshots snapshots,ObjectProvider<GmieRuntime> gmie,JdbcTemplate jdbc,PlatformTransactionManager manager,MeterRegistry meters) {
        // This component can observe an explicitly installed synthetic transport. It does not start an acquisition.
        require(env.acceptsProfiles(Profiles.of("integration")) && !config.access().authoritativeReads());
        for (String flag:List.of("sentinel.provider.live-enabled","sentinel.bss.enabled","sentinel.acquisition.enabled",
                "sentinel.messaging.enabled","sentinel.forecast.enabled","sentinel.forecast.outbound.enabled")) {
            require(!env.getProperty(flag,Boolean.class,false));
        }
        require("127.0.0.1".equals(env.getProperty("server.address","127.0.0.1")) &&
                config.storage().database().matches("sentinel_it_[a-f0-9]{12}"));
        approval=UUID.fromString(env.getRequiredProperty(PREFIX+"approval"));
        require(!approval.equals(new UUID(0,0)));
        expires=Instant.parse(env.getRequiredProperty(PREFIX+"expires-at"));
        require(clock.now().isBefore(expires) && expires.isBefore(clock.now().plus(Duration.ofHours(8))));
        horizons=Arrays.stream(env.getProperty(PREFIX+"horizons","M1,M3,M5,M10,M15,M25,M30,M60,REMAINING_SESSION")
                .split(",")).map(ForecastHorizon::valueOf).distinct().toList();
        require(!horizons.isEmpty());
        this.baskets=baskets;
        this.snapshots=snapshots;
        this.gmie=gmie;
        this.clock=clock;
        this.jdbc=jdbc;
        this.meters=meters;
        prefix=config.storage().schema()+".";
        tx=new TransactionTemplate(manager);
        tx.setTimeout(15);
        calendar=MarketCalendar.load(technical.calendarFile(),technical.calendarSha256());
        polling=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("sentinel-operational-cut").factory());
        polling.scheduleWithFixedDelay(this::poll,0,250,TimeUnit.MILLISECONDS);
    }

    private void poll() {
        try {
            Instant before=clock.now();
            purge();
            if (!before.isBefore(expires)) return;
            var recent=jdbc.query("""
                    SELECT b.id,b.predecessor,b.profile,b.market_cut,b.knowledge_cut,b.available_at,b.retain_until
                    FROM %1$sbasket_fixture_revision b
                    WHERE b.available_at<? AND b.available_at>?
                      AND NOT EXISTS (SELECT 1 FROM %1$soperational_forecast_cut q WHERE q.basket_revision=b.id)
                    ORDER BY b.available_at,b.id LIMIT 2
                    """.formatted(prefix),(rs,i)->new Candidate(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                    rs.getString(3),rs.getObject(4,OffsetDateTime.class).toInstant(),rs.getObject(5,OffsetDateTime.class).toInstant(),
                    rs.getObject(6,OffsetDateTime.class).toInstant(),rs.getObject(7,OffsetDateTime.class).toInstant()),
                    sql(before),sql(before.minus(Duration.ofDays(1))));
            for (var cut:recent) materialize(cut);
        } catch (RuntimeException failure) {
            meters.counter("sentinel.operational.projection.errors").increment();
        }
    }

    private void materialize(Candidate cut) {
        long started=System.nanoTime();
        var asOf=clock.now();
        var record=baskets.read(cut.id(),asOf);
        if (record==null) {
            // An already witnessed revision that no longer passes the underlying guards is terminal for this qualification.
            insert(cut,null,List.of(),System.nanoTime()-started);
            return;
        }
        MarketCalendar.Window segment=calendar.windowsBetween(cut.market().minus(Duration.ofDays(1)),cut.market().plus(Duration.ofDays(1)))
                .stream().filter(w -> (w.phase()==MarketData.Phase.CONTINUOUS || w.phase()==MarketData.Phase.SPECIAL_CONTINUOUS)
                        && w.from().isBefore(cut.market()) && w.to().isAfter(cut.market())
                        && !record.state().start().isBefore(w.from())).findFirst().orElse(null);
        var values=financial(record,asOf);
        var projectedAt=clock.now();
        var vector=OperationalProjection.observed(record,segment,projectedAt,values,intelligence(record,asOf));
        var obligations=OperationalProjection.obligations(vector,horizons,projectedAt);
        insert(cut,vector,obligations,System.nanoTime()-started);
    }

    private List<OperationalProjection.PlanEvidence> intelligence(BasketStore.Revision record,Instant before) {
        if (record.state().profile()!=com.zerored.sentinel.basket.BasketState.Mode.GMIE_SYNTHETIC) return List.of();
        GmieRuntime runtime=gmie.getIfAvailable();
        if (runtime==null) return List.of();
        var source=snapshots.read(record.state().companyRevision(),before,runtime.installations());
        if (source==null) return List.of();
        return source.state().plans().stream().map(plan->new OperationalProjection.PlanEvidence(plan.plan(),plan.binding(),
                plan.request(),plan.sourceDecision(),plan.durableAt(),plan.expires(),plan.status(),
                plan.rows().stream().map(row->new OperationalProjection.Assessment(row.family(),row.subject(),row.revision(),
                        row.predecessor(),row.state())).toList())).toList();
    }

    private Map<UUID,JsonNode> financial(BasketStore.Revision record,Instant before) {
        var refs=record.state().inputs().stream().flatMap(i->i.financial().stream())
                .map(f->f.revision().toString()).distinct().sorted().toList();
        require(refs.size()<=400);
        if (refs.isEmpty()) return Map.of();
        var values=new HashMap<UUID,JsonNode>();
        jdbc.query("""
                SELECT id,payload,input_ids,known_at,input_cut FROM %1$scalculation_revision
                WHERE id=ANY(string_to_array(?,',')::uuid[]) AND family='fundamental'
                 AND known_at<? AND retain_until>clock_timestamp()
                 AND (invalidated_at IS NULL OR invalidated_at>=?)
                 AND NOT %1$sanalytical_evidence_withdrawn(input_ids,input_cut,?)
                """.formatted(prefix),rs->{
            var row=json.readTree(rs.getString("payload"));
            var fact=json.createObjectNode().put("revision",rs.getObject("id",UUID.class).toString())
                    .put("knownAt",rs.getObject("known_at",OffsetDateTime.class).toInstant().toString())
                    .put("inputCut",rs.getObject("input_cut",OffsetDateTime.class).toInstant().toString());
            fact.set("inputs",json.readTree(rs.getString("input_ids")));
            var result=row.path("result");
            fact.set("basis",result.path("context"));
            fact.set("periodEnd",result.path("end"));
            var selected=fact.putArray("qualifiedMetrics");
            for (var metric:result.path("values")) {
                if (List.of("operating_revenue","gross_margin","operating_margin","market_cap","free_float_market_cap",
                        "effective_ordinary_shares","pe","pb","ps","enterprise_value","earnings_yield")
                        .contains(metric.path("definition").path("key").asString())) selected.add(metric);
            }
            values.put(rs.getObject("id",UUID.class),fact);
        },String.join(",",refs),sql(record.state().cut().knowledge()),sql(before),sql(before));
        return Map.copyOf(values);
    }

    private void insert(Candidate source,OperationalProjection.Vector vector,List<OperationalProjection.Obligation> work,long nanos) {
        String body=vector==null?null:json.writeValueAsString(vector);
        require(body==null || body.getBytes(StandardCharsets.UTF_8).length<=4_194_304);
        Instant until=expires.isBefore(source.expiry())?expires:source.expiry();
        String state=body==null?"SOURCE_CLOSED":work.isEmpty()?"CONTEXT_ONLY":"WITHHELD";
        tx.executeWithoutResult(status -> {
            if (!clock.now().isBefore(expires)) return;
            String canonical=body==null?null:jdbc.queryForObject("SELECT (?::jsonb)::text",String.class,body);
            String digest=canonical==null?null:ForecastCatalog.digest(canonical.getBytes(StandardCharsets.UTF_8));
            int created=jdbc.update("""
                    INSERT INTO %1$soperational_forecast_cut (basket_revision,predecessor,profile,source_witness,
                     market_boundary,source_knowledge,approval,expires_at,disposition,projection,projection_digest,assembly_nanos)
                    VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,?,?) ON CONFLICT DO NOTHING
                    """.formatted(prefix),source.id(),source.predecessor(),source.profile(),sql(source.witness()),
                    sql(source.market()),sql(source.knowledge()),approval,sql(until),state,canonical,digest,nanos);
            if (created==0) return;
            if (work.isEmpty()) return;
            var duties=json.createArrayNode();
            for (var o:work) duties.addObject().put("horizon",o.horizon().name()).put("subject",o.subject())
                    .put("target_at",o.target()==null?null:o.target().toString())
                    .put("authority_disposition",o.authority()).put("timing_disposition",o.timing());
            int inserted=jdbc.update("""
                    INSERT INTO %1$soperational_forecast_obligation (basket_revision,horizon,subject,target_at,
                     authority_disposition,timing_disposition,disposition)
                    SELECT ?,horizon,subject,target_at,authority_disposition,timing_disposition,'WITHHELD'
                    FROM jsonb_to_recordset(?::jsonb) AS x(horizon text,subject text,target_at timestamptz,
                     authority_disposition text,timing_disposition text)
                    """.formatted(prefix),source.id(),duties.toString());
            require(inserted==work.size());
        });
        meters.timer("sentinel.operational.projection.assembly").record(nanos,TimeUnit.NANOSECONDS);
    }

    UUID historyApproval(Instant now) {
        return now.isBefore(expires)?approval:null;
    }

    JsonNode read(UUID source) {
        Instant before=clock.now();
        if (!before.isBefore(expires)) return null;
        var basket=baskets.read(source,before);
        if (basket==null) return null;
        var view=jdbc.query("""
                SELECT projection::text AS projection,projection_digest,recorded_at FROM %1$soperational_forecast_cut
                WHERE basket_revision=? AND expires_at>clock_timestamp() AND recorded_at<? AND projection IS NOT NULL
                """.formatted(prefix),(rs,i)->{
            String body=rs.getString("projection");
            require(ForecastCatalog.digest(body.getBytes(StandardCharsets.UTF_8)).equals(rs.getString("projection_digest")));
            var result=json.createObjectNode().put("projectionDigest",rs.getString("projection_digest"))
                    .put("recordedAt",rs.getObject("recorded_at",OffsetDateTime.class).toInstant().toString());
            result.set("projection",json.readTree(body));
            return (JsonNode)result;
        },source,sql(before)).stream().findFirst().orElse(null);
        if (view==null) return null;
        var originalRefs=new java.util.HashSet<String>();
        view.path("projection").path("companies").forEach(company ->
                company.path("financialValues").forEach(value -> originalRefs.add(value.path("revision").asString())));
        if (!originalRefs.isEmpty()) {
            var allowed=financial(basket,before).keySet().stream().map(UUID::toString).collect(java.util.stream.Collectors.toSet());
            if (!allowed.containsAll(originalRefs)) return null;
        }
        return view;
    }

    private void purge() {
        jdbc.update("""
                UPDATE %1$soperational_forecast_cut SET projection=NULL WHERE basket_revision IN (
                    SELECT basket_revision FROM %1$soperational_forecast_cut
                    WHERE projection IS NOT NULL AND expires_at<=clock_timestamp()
                    ORDER BY expires_at LIMIT 8 FOR UPDATE SKIP LOCKED)
                """.formatted(prefix));
    }

    @PreDestroy void shutdown() {
        polling.shutdown();
        try {
            if (!polling.awaitTermination(5,TimeUnit.SECONDS)) polling.shutdownNow();
        } catch (InterruptedException interrupted) {
            polling.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
