package com.zerored.sentinel.financial;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.intelligence.CalculationDispatch;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import com.zerored.sentinel.intelligence.FixtureAccess;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQueryService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import static com.zerored.sentinel.financial.FinancialFacts.*;

@RestController
@RequestMapping("/api/v1/financial")
@ConditionalOnProperty(prefix="sentinel.financial",name="enabled",havingValue="true")
@EnableConfigurationProperties(FinancialSettings.class)
class FinancialController {
    private static final String FAMILY="fundamental";
    private final FinancialSettings settings;
    private final FinancialStore store;
    private final CalculationLedger ledger;
    private final FinancialAssembly assembly;
    private final Clock clock;
    private final Semaphore workers;
    private final CalculationDispatch dispatch;
    private final boolean automatic;
    private final Duration cadence;
    private final int repairPageSize;
    private final tools.jackson.databind.json.JsonMapper json=ReferenceFormat.mapper();

    FinancialController(FinancialSettings settings,FinancialStore store,CalculationLedger ledger,SentinelSettings configuration,
                        JdbcTemplate jdbc,ReferenceQueryService reference,Clock clock,CalculationDispatch dispatch,
                        @Value("${sentinel.calculations.financial:false}") boolean automatic,
                        @Value("${sentinel.calculations.valuation-cadence:5s}") Duration cadence,
                        @Value("${sentinel.calculations.repair-page:32}") int repairPageSize) {
        this.settings=settings;this.store=store;this.ledger=ledger;this.clock=clock;
        this.assembly=new FinancialAssembly(jdbc,configuration.storage().schema(),reference,settings);
        this.workers=new Semaphore(settings.workers());
        this.dispatch=dispatch;
        this.automatic=automatic;
        this.cadence=cadence;
        if (repairPageSize<1||repairPageSize>128) throw new IllegalArgumentException("Invalid financial repair page size");
        this.repairPageSize=repairPageSize;
    }

    @PostConstruct
    void startDispatch() {
        if (automatic) dispatch.register(List.of("FINANCIAL","PRICE"),settings.fixtureExpiresAt(),cadence,
                () -> { store.witness(); store.reconcileCalculationObligations(settings.fixtureSource()); ledger.witness(FAMILY); },this::automate);
    }

    private void automate(CalculationDispatch.Work work) {
        if ("FINANCIAL".equals(work.kind())) {
            var period=store.filingPeriod(work.source(),settings.fixtureSource());
            if (period==null) throw new IllegalStateException("Filing must be witnessed before calculation");
            var sweep=ledger.beginRepair(work,FAMILY);
            var known=sweep.before();
            if (known.isAfter(ReferenceFormat.now(clock))) throw new IllegalStateException("Financial repair cut is ahead of the host clock");
            var market=work.market().plusNanos(1000);
            if (market.isAfter(known)) throw new IllegalStateException("Filing availability is at the current boundary");
            if (sweep.cursor()==null) {
                for (var target : FinancialPeriods.Target.values()) {
                    var command=new Query(period.context(),period.end(),target,new Cut(market,known),null);
                    persist(new Command(command,null),work);
                }
            }
            var affected=ledger.financialRepairs(work.subject(),period.context(),period.end(),sweep,repairPageSize+1);
            int repaired=0;
            int unavailable=0;
            for (var prior : affected.subList(0,Math.min(affected.size(),repairPageSize))) {
                var query=json.readValue(prior.payload(),Detail.class).query();
                var replacement=new Query(query.context(),query.end(),query.period(),new Cut(query.cut().market(),known),query.listing());
                try {
                    persist(new Command(replacement,null),work);
                    repaired++;
                } catch (IllegalArgumentException sourceUnavailable) {
                    unavailable++;
                    ledger.invalidate(FAMILY,work.subject(),prior.cursor(),known,work);
                }
            }
            if (affected.size()>repairPageSize) {
                dispatch.continueAfter(work,affected.get(repairPageSize-1).cursor(),repaired,unavailable);
            }
        } else {
            var host=ReferenceFormat.now(clock);
            var durable=ledger.databaseNow();
            var known=host.isBefore(durable)?host:durable;
            if (known.isBefore(work.market())) throw new IllegalStateException("Price cadence boundary is not yet visible on both clocks");
            var cut=new Cut(work.market(),known);
            var periods=store.latestPeriods(work.subject(),settings.fixtureSource(),cut);
            if (periods.size()>8) throw new IllegalArgumentException("Too many qualified financial contexts");
            for (var period:periods) {
                var command=new Query(period.context(),period.end(),FinancialPeriods.Target.QUARTER,cut,
                        UUID.fromString(work.variant()));
                persist(new Command(command,null),work);
            }
        }
    }

    record Query(Context context,LocalDate end,FinancialPeriods.Target period,Cut cut,UUID listing) {}
    record Command(Query query,UUID predecessor) {}
    record Detail(Query query,UUID referenceEdition,FinancialMath.Calculation result) {}

    @PostMapping("/filings")
    ResponseEntity<?> ingest(HttpServletRequest request) throws IOException {
        authorise(request,true);
        if(!workers.tryAcquire())return busy();
        try {
            byte[] content=read(request,524_288);
            var filing=json.readValue(content,Filing.class);
            if(filing==null||!settings.fixtureSource().equals(filing.source()))throw new IllegalArgumentException("Fixture source mismatch");
            var now=ReferenceFormat.now(clock);
            var authority=assembly.authority(filing.context(),now,now);
            var imported=store.submit(content,expiry(authority.retainUntil()),selected->{
                if(!filing.equals(selected))throw new IllegalArgumentException("Filing identity mismatch");
            });
            store.witness();
            return response(imported);
        } finally {workers.release();}
    }

    @PostMapping("/facts")
    ResponseEntity<?> facts(HttpServletRequest request) throws IOException {
        authorise(request,false);
        if(!workers.tryAcquire())return busy();
        try {
            var query=json.readValue(read(request,8192),Query.class);
            require(query);
            var authority=assembly.authority(query.context(),query.cut().market(),query.cut().knowledge());
            store.witness();
            var statements=inputs(query).stream().filter(p->p.period().endExclusive().equals(query.end())).toList();
            return response(Map.of("revision",authority.edition(),"statements",statements,"mode",query.cut().mode()));
        } finally {workers.release();}
    }

    @PostMapping("/cuts")
    ResponseEntity<?> calculate(HttpServletRequest request) throws IOException {
        authorise(request,true);
        if(!workers.tryAcquire())return busy();
        try {
            var command=json.readValue(read(request,8192),Command.class);
            if(command==null)throw new IllegalArgumentException("Calculation command missing");
            return response(Map.of("id",persist(command,null),"variant",variant(command.query())));
        } finally {workers.release();}
    }

    @GetMapping("/cuts")
    ResponseEntity<?> detail(HttpServletRequest request,@RequestParam UUID issuer,@RequestParam String variant,
                             @RequestParam Instant market,@RequestParam Instant knownBefore,@RequestParam(required=false) String metric) {
        authorise(request,false);
        if(!ReferenceFormat.instant(market)||!ReferenceFormat.instant(knownBefore)
                ||!ReferenceFormat.matches(variant,"SNT05-[12]/[a-f0-9]{64}")||knownBefore.isBefore(market))throw new IllegalArgumentException("Invalid cut");
        if(!workers.tryAcquire())return busy();
        try {
            ledger.witness(FAMILY);
            var revision=ledger.read(FAMILY,issuer,variant,market,knownBefore);
            if(revision==null)return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
            var value=json.readValue(revision.payload(),Detail.class);
            var prior=value.query();
            var query=new Query(prior.context(),prior.end(),prior.period(),new Cut(prior.cut().market(),knownBefore),prior.listing());
            try {
                if (!json.valueToTree(resolve(query).references()).equals(json.readTree(revision.inputIds()))) {
                    return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
                }
            } catch (IllegalArgumentException unavailable) {
                return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
            }
            Object output=value;
            if(metric!=null) {
                var selected=value.result().values().stream().filter(m->m.definition().key().equals(metric)).findFirst();
                if(selected.isEmpty())return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
                output=Map.of("calculation",selected.orElseThrow(),"query",value.query(),"inputs",value.result().inputs(),
                        "referenceEdition",value.referenceEdition(),"actions",value.result().actionEvidence(),
                        "price",java.util.Optional.ofNullable(value.result().price()).stream().toList());
            }
            return response(Map.of("id",revision.id(),"knownAt",revision.knownAt(),"value",output,
                    "predecessor",java.util.Optional.ofNullable(revision.predecessor()).stream().toList()));
        } finally {workers.release();}
    }

    @PostMapping("/corrections")
    ResponseEntity<?> correct(HttpServletRequest request,@RequestParam String superseded,@RequestParam Instant knownBefore,
                              @RequestParam(defaultValue="10") int maximum) {
        authorise(request,true);
        if(maximum<1||maximum>25||!ReferenceFormat.instant(knownBefore)||knownBefore.isAfter(ReferenceFormat.now(clock))) {
            throw new IllegalArgumentException("Invalid correction batch");
        }
        if(!workers.tryAcquire())return busy();
        try {
            var affected=ledger.impacted(FAMILY,superseded,maximum);
            var rebuilt=new ArrayList<UUID>();
            for(var impact:affected) {
                var q=json.readValue(impact.payload(),Detail.class).query();
                var replacement=new Query(q.context(),q.end(),q.period(),new Cut(q.cut().market(),knownBefore),q.listing());
                rebuilt.add(persist(new Command(replacement,impact.id()),null));
            }
            return response(Map.of("rebuilt",rebuilt,"possiblyMore",affected.size()==maximum));
        } finally {workers.release();}
    }

    private record Resolved(Detail detail,List<String> references,Instant retention) {}

    private UUID persist(Command command,CalculationDispatch.Work claim) {
        var q=command.query();
        require(q);
        var resolved=resolve(q);
        var draft=new CalculationLedger.Draft(FAMILY,q.context().issuer(),variant(q),q.cut().market(),
                q.cut().knowledge(),resolved.references(),resolved.detail(),command.predecessor(),resolved.retention());
        var id=claim==null?ledger.append(draft):ledger.appendOperational(draft,claim);
        ledger.witness(FAMILY);
        return id;
    }

    private Resolved resolve(Query q) {
        var authority=assembly.authority(q.context(),q.cut().market(),q.cut().knowledge());
        var quote=assembly.price(authority,q.listing(),q.cut());
        var source=FinancialPeriods.witnessed(inputs(q),q.context(),q.cut());
        var actions=assembly.actions(authority);
        var result=FinancialMath.calculate(source,q.end(),q.period(),q.cut(),quote==null?null:quote.price(),
                settings.maxPriceAge(),actions);
        var earliest=expiry(authority.retainUntil());
        if(quote!=null&&quote.retainUntil().isBefore(earliest))earliest=quote.retainUntil();
        for(var input:result.inputs())if(input.retainUntil().isBefore(earliest))earliest=input.retainUntil();
        var refs=new ArrayList<String>(result.factIds().stream().map(UUID::toString).toList());
        refs.add(authority.edition().toString());
        refs.addAll(result.actionEvidence());
        if(quote!=null)refs.add(quote.price().revision());
        return new Resolved(new Detail(q,authority.edition(),result),List.copyOf(refs),earliest);
    }

    private String variant(Query q) {
        return "SNT05-2/"+MarketNormalizer.digest(json.writeValueAsBytes(List.of(q.context(),q.end(),q.period(),
                q.listing()==null?"issuer-only":q.listing(),settings.fixtureSource(),settings.maxPriceAge().toString())));
    }

    private List<Statement> inputs(Query q) {return store.statements(q.context().issuer(),settings.fixtureSource(),q.context(),q.cut());}
    private void authorise(HttpServletRequest request,boolean write) {
        FixtureAccess.require(request,write?settings.operatorBearer():settings.readBearer(),settings.fixtureExpiresAt(),clock);
    }
    private void require(Query q) {
        if(q==null||q.context()==null||q.period()==null||q.end()==null||q.cut()==null
                ||q.cut().knowledge().isAfter(ReferenceFormat.now(clock)))throw new IllegalArgumentException("Financial cut unavailable");
    }
    private Instant expiry(Instant sourceApproval) {
        var now=ReferenceFormat.now(clock);
        return java.util.stream.Stream.of(sourceApproval,settings.fixtureExpiresAt(),now.plus(settings.retention()))
                .filter(java.util.Objects::nonNull).min(Instant::compareTo).orElseThrow();
    }
    private static byte[] read(HttpServletRequest request,int maximum) throws IOException {
        byte[] content=request.getInputStream().readNBytes(maximum+1);
        if(content.length>maximum)throw new IllegalArgumentException("Request exceeds fixture bound");
        return content;
    }
    private static ResponseEntity<?> response(Object value) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    private static ResponseEntity<?> busy() {return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();}

    @ExceptionHandler({IllegalArgumentException.class,IOException.class,tools.jackson.core.JacksonException.class})
    ResponseEntity<?> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("error","FINANCIAL_INPUT_UNQUALIFIED"));
    }
}
