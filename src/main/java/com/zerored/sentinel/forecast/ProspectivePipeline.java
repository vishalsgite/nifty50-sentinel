package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.technical.TechnicalSettings;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;
import static com.zerored.sentinel.forecast.ProspectiveEvidence.micros;

import com.zerored.sentinel.forecast.ProspectiveSchedule.Failure;
import com.zerored.sentinel.forecast.ProspectiveSchedule.Slot;

/** Owns the trusted, automatic freeze. Forecast HTTP submission still recognizes only installed fixture IDs. */
final class ProspectivePipeline {
    private static final String PREFIX="sentinel.forecast.prospective.";
    private final ForecastCatalog catalog;
    private final ForecastStore store;
    private final ProspectiveSchedule schedule;
    private final ProspectiveAssembly assembly;
    private final Map<Instant,Slot> slots;
    private final List<String> horizons;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate read;
    private final Instant expiry;
    private final MeterRegistry metrics;
    private Instant sealed;
    private Instant lastFailureMinute;
    private Instant reconciled=Instant.EPOCH;

    ProspectivePipeline(Environment env,SentinelSettings config,TechnicalSettings technical,ReferenceQueryService refs,
                        JdbcTemplate jdbc,PlatformTransactionManager manager,ObjectMapper json,ForecastCatalog catalog,
                        ForecastStore store,MeterRegistry metrics) {
        require(env.acceptsProfiles(Profiles.of("integration")) && !config.access().authoritativeReads()
                && config.storage().database().matches("sentinel_it_[a-f0-9]{12}")
                && !env.getProperty("sentinel.operational-qualification.enabled",Boolean.class,false)
                && env.getProperty("sentinel.technical.enabled",Boolean.class,false));
        String datasource=env.getRequiredProperty("spring.datasource.url");
        require(datasource.matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{1,5}/"+config.storage().database()));
        this.jdbc=jdbc;
        this.json=json;
        this.catalog=catalog;
        this.store=store;
        this.metrics=metrics;
        var now=now();
        UUID approval=UUID.fromString(env.getRequiredProperty(PREFIX+"approval"));
        require(!approval.equals(new UUID(0,0)));
        expiry=Instant.parse(env.getRequiredProperty(PREFIX+"expires-at"));
        require(expiry.isBefore(now.plus(Duration.ofHours(8))));
        String benchmark=env.getRequiredProperty("sentinel.technical.benchmark-source");
        String cashRights=env.getRequiredProperty(PREFIX+"cash-rights");
        require(benchmark.matches("synthetic-[A-Za-z0-9_.-]{1,60}") && cashRights.matches("[A-Za-z0-9_.-]{1,64}"));
        UUID authority=UUID.fromString(env.getRequiredProperty("sentinel.technical.benchmark-authority"));
        MarketCalendar calendar=MarketCalendar.load(technical.calendarFile(),technical.calendarSha256());
        Set<Integer> decisions=Arrays.stream(env.getProperty(PREFIX+"elapsed-minutes","32,40,48,56,64,72,80,88").split(","))
                .map(Integer::valueOf).collect(Collectors.toUnmodifiableSet());
        require(!decisions.isEmpty() && decisions.stream().allMatch(n->n>=32&&n<=88));
        String grant=ForecastCatalog.digest((approval+"/"+expiry+"/"+cashRights+"/"+benchmark+"/"+authority)
                .getBytes(StandardCharsets.UTF_8));
        horizons=catalog.horizons().stream().sorted().toList();
        String binding=ForecastCatalog.digest((grant+"/"+technical.calendarSha256()+"/"+String.join(",",horizons)
                +"/"+decisions.stream().sorted().toList()).getBytes(StandardCharsets.UTF_8));
        var writes=new TransactionTemplate(manager);
        writes.setTimeout(5);
        schedule=new ProspectiveSchedule(jdbc,writes,config.storage().schema(),catalog.modelId(),binding);
        require(now.isBefore(expiry) || schedule.enrolled());
        slots=calendar.windowsBetween(now.minusSeconds(9600),expiry.plusSeconds(9600)).stream()
                .filter(w -> (w.phase()==Phase.CONTINUOUS || w.phase()==Phase.SPECIAL_CONTINUOUS)
                        && w.from().equals(w.from().truncatedTo(ChronoUnit.MINUTES)) && w.to().equals(w.from().plusSeconds(9600)))
                .flatMap(w->decisions.stream().map(m->new Slot(w.from().plusSeconds(m*60L),w)))
                .filter(slot->!slot.decision().isBefore(now.truncatedTo(ChronoUnit.MINUTES)) && slot.decision().isBefore(expiry))
                .collect(Collectors.toUnmodifiableMap(Slot::decision,Function.identity()));
        schedule.enroll(List.copyOf(slots.values()),expiry,technical.calendarSha256(),horizons);
        assembly=new ProspectiveAssembly(json,refs,new ProspectiveEvidence(jdbc,config.storage().schema(),json),calendar,
                technical.calendarSha256(),benchmark,authority,cashRights,catalog,grant);
        read=new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setTimeout(10);
    }

    void tick() {
        try {
            Instant now=now();
            if (!now.isBefore(reconciled.plusSeconds(1))) {
                schedule.reconcile();
                store.reconcileInputs(catalog.modelId());
                reconciled=now;
            }
            if (!now.isBefore(expiry)) return;
            Instant t=now.truncatedTo(ChronoUnit.MINUTES);
            if (t.equals(sealed) || now.isBefore(t.plusMillis(125)) || now.isAfter(t.plusSeconds(20))) return;
            Slot slot=slots.get(t);
            if (slot==null) return;
            Instant attempt=schedule.begin(t);
            if (attempt==null) return;
            try {
                long started=System.nanoTime();
                var frozen=read.execute(status->assembly.assemble(slot.session(),t,now,expiry));
                var assembled=now();
                if (!assembled.isBefore(frozen.expiry())) {
                    schedule.failed(t,attempt,Failure.AUTHORITY_UNAVAILABLE);
                    return;
                }
                if (freeze(frozen,t,assembled,attempt)) {
                    sealed=t;
                    metrics.timer("sentinel.forecast.prospective.assembly").record(Duration.ofNanos(System.nanoTime()-started));
                }
            } catch (RuntimeException failure) {
                try {
                    schedule.failed(t,attempt,classify(failure));
                } catch (DataAccessException | TransactionException unavailable) {
                    failure.addSuppressed(unavailable);
                }
                throw failure;
            }
        } catch (RuntimeException unavailable) {
            // The cutoff is fixed. A retry never uses receipts after it.
            metrics.counter("sentinel.forecast.prospective.failure","type",unavailable.getClass().getSimpleName()).increment();
            Instant minute=Instant.now().truncatedTo(ChronoUnit.MINUTES);
            if (!minute.equals(lastFailureMinute)) {
                lastFailureMinute=minute;
                org.slf4j.LoggerFactory.getLogger(ProspectivePipeline.class).warn("Prospective freeze deferred",unavailable);
            }
        }
    }

    private static Failure classify(RuntimeException failure) {
        if (failure instanceof ProspectiveAssembly.AuthorityUnavailable) return Failure.AUTHORITY_UNAVAILABLE;
        if (failure instanceof ResponseStatusException status) {
            if (status.getStatusCode().value()==429) return Failure.QUEUE_UNAVAILABLE;
            if (status.getStatusCode().value()==403) return Failure.AUTHORITY_UNAVAILABLE;
        }
        if (failure instanceof org.springframework.dao.QueryTimeoutException) return Failure.SOURCE_UNAVAILABLE;
        if (failure instanceof DataAccessException || failure instanceof TransactionException) return Failure.RUNTIME_UNAVAILABLE;
        return Failure.WITHHELD;
    }

    private boolean freeze(ProspectiveAssembly.Frozen frozen, Instant t, Instant assembled, Instant attempt) {
        var body=frozen.body().put("assembled",micros(assembled));
        boolean full=true;
        for (var row:body.path("rows")) {
            var proof=(ObjectNode)row.path("proof");
            boolean eligible=proof.path("reason").isNull();
            full &= eligible;
            proof.put("featurePublished",micros(assembled)).put("featureRevision",
                    ForecastCatalog.digest(json.writeValueAsBytes(row)));
        }
        byte[] bytes=json.writeValueAsBytes(body);
        require(bytes.length<=4_194_304);
        String id=ForecastCatalog.digest(bytes);
        var index=body.path("index");
        boolean direct=index.path("anchor").isNumber() && index.path("x").has("lag5");
        var proof=json.createObjectNode().put("instrument",index.path("listing").asString()).put("basis","PRICE_INDEX")
                .put("inputs",id).put("referenceDigest",body.path("referenceDigest").asString())
                .put("featureSchema",body.path("featureSchema").asString()).putNull("syntheticReplayClock")
                .put("status",!direct?"INDEX_UNAVAILABLE":full?"COMPLETE":"INCOMPLETE_BASKET");
        proof.set("anchor",index.path("anchor"));
        proof.set("indexRevision",index.path("revision"));
        proof.set("indexObservation",index.path("observation"));
        proof.set("divisor",body.path("divisor"));
        var roster=proof.putArray("companies");
        for (var row:body.path("rows")) roster.add(row.path("proof"));
        var options=proof.putArray("estimates");
        if (direct) {
            var names=new java.util.TreeSet<String>();
            // Every supported horizon has the same estimator families. Their selection remains frozen per horizon.
            catalog.proofs().values().stream().map(p->p.path("estimates")).forEach(a->a.forEach(k->names.add(k.asString())));
            for (String k:List.of("bottom","product","hybrid")) if (!full) names.remove(k);
            names.forEach(options::add);
        }
        var card=json.createObjectNode().put("id",id).put("slot","prospective").put("kind","SYNTHETIC_PROSPECTIVE")
                .put("published",assembled.toString()).put("expires",frozen.expiry().toString())
                .put("grant",body.path("grant").asString()).put("sourceSchema",ProspectiveFeatures.VERSION)
                .put("edition",body.path("edition").asString()).put("decision",micros(t))
                .put("session",body.path("session").asLong()).put("sessionEnd",body.path("sessionEnd").asLong());
        return schedule.freeze(t,attempt,id,()->store.freeze(card,new String(bytes,StandardCharsets.UTF_8),proof,
                catalog.modelId(),t,frozen.edition(),index.path("source").asString(),frozen.market(),frozen.index(),horizons));
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant();
    }
}
