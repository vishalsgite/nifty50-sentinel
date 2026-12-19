package com.zerored.sentinel.technical;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Set;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.intelligence.CalculationDispatch;
import com.zerored.sentinel.market.store.CandleRevisions;
import com.zerored.sentinel.history.History;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import com.zerored.sentinel.technical.TechnicalInputs.Source;
import com.zerored.sentinel.intelligence.FixtureAccess;
import com.zerored.sentinel.intelligence.Measures.Result;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQueryService;
import jakarta.servlet.http.HttpServletRequest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/technical")
@ConditionalOnProperty(prefix="sentinel.technical",name="enabled",havingValue="true")
@EnableConfigurationProperties(TechnicalSettings.class)
public class TechnicalController {
    private final TechnicalSettings settings;
    private final CalculationLedger ledger;
    private final TechnicalAssembly inputs;
    private final TechnicalEngine engine;
    private final Clock clock;
    private final String policy;
    private final CalculationDispatch dispatch;
    private final CandleRevisions candles;
    private final boolean automatic;
    private final int historyDays;
    private final int dailyHistoryDays;
    private final int liveHistoryDays;
    private final int maximumSnapshots;
    private final int repairPageSize;
    private final Timer assemblyTime;
    private final Timer mathematicsTime;
    private final Timer publicationTime;
    private final Timer candleTime;
    private final MeterRegistry meters;
    private final TechnicalStateStore states;
    private final BenchmarkStore benchmark;
    private final com.zerored.sentinel.intelligence.SourceWithdrawals withdrawals;
    private final org.springframework.transaction.support.TransactionTemplate stateReads;
    private final boolean incremental;
    private final java.util.concurrent.Semaphore limit=new java.util.concurrent.Semaphore(2);

    TechnicalController(TechnicalSettings settings,SentinelSettings configuration,CalculationLedger ledger,
                        JdbcTemplate jdbc,ReferenceQueryService reference,Clock clock,CalculationDispatch dispatch,
                        CandleRevisions candles,MeterRegistry meters,org.springframework.transaction.PlatformTransactionManager transactions,
                        com.zerored.sentinel.intelligence.SourceWithdrawals withdrawals,
                        @Value("${sentinel.technical.benchmark-source:}") String benchmarkSource,
                        @Value("${sentinel.technical.benchmark-authority:}") String benchmarkAuthority,
                        @Value("${sentinel.calculations.incremental-live:true}") boolean incremental,@Value("${sentinel.calculations.technical:false}") boolean automatic,
                        @Value("${sentinel.calculations.history-days:20}") int historyDays,
                        @Value("${sentinel.calculations.daily-history-days:120}") int dailyHistoryDays,
                        @Value("${sentinel.calculations.live-history-days:30}") int liveHistoryDays,
                        @Value("${sentinel.calculations.maximum-snapshots:20000}") int maximumSnapshots,
                        @Value("${sentinel.calculations.repair-page:32}") int repairPageSize) {
        this.settings=settings;this.ledger=ledger;this.clock=clock;
        this.withdrawals=withdrawals;
        var calendar=MarketCalendar.load(settings.calendarFile(),settings.calendarSha256());
        inputs=new TechnicalAssembly(jdbc,configuration.storage().schema(),reference,calendar,settings,clock);
        engine=new TechnicalEngine(settings.windows(),settings.annualization());
        var mapper=ReferenceFormat.mapper();
        policy=MarketNormalizer.digest(mapper.writeValueAsBytes(
                List.of("SNT04-3",settings.windows(),settings.calendarSha256(),"session-prefix-v2","book-at-minute-close-v1",
                        liveHistoryDays,java.util.Optional.ofNullable(settings.annualization()).stream().toList())));
        this.dispatch=dispatch;
        this.candles=candles;
        this.automatic=automatic;
        if (liveHistoryDays<0||liveHistoryDays>31||historyDays<0||historyDays>366||dailyHistoryDays<1||dailyHistoryDays>366||maximumSnapshots<1||maximumSnapshots>200_000||repairPageSize<1||repairPageSize>128) {
            throw new IllegalArgumentException("Invalid technical dispatch bounds");
        }
        this.historyDays=historyDays;
        this.dailyHistoryDays=dailyHistoryDays;
        this.liveHistoryDays=liveHistoryDays;
        this.maximumSnapshots=maximumSnapshots;
        this.repairPageSize=repairPageSize;
        assemblyTime=meters.timer("sentinel.technical.calculation","stage","assembly");
        mathematicsTime=meters.timer("sentinel.technical.calculation","stage","mathematics");
        publicationTime=meters.timer("sentinel.technical.calculation","stage","result-publication");
        candleTime=meters.timer("sentinel.technical.calculation","stage","candle-rebuild");
        this.meters=meters;
        this.incremental=incremental;
        states=new TechnicalStateStore(jdbc,transactions,ledger,configuration.storage().schema());
        benchmark=new BenchmarkStore(jdbc,transactions,configuration.storage().schema(),new BenchmarkStore.Policy(
                benchmarkSource.isEmpty()?null:benchmarkSource,benchmarkAuthority.isEmpty()?null:UUID.fromString(benchmarkAuthority),
                configuration.reference().indexId(),settings.calendarSha256(),settings.fixtureExpiresAt()));
        stateReads=new org.springframework.transaction.support.TransactionTemplate(transactions);
        stateReads.setReadOnly(true);
        stateReads.setTimeout(15);
        stateReads.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @PostConstruct
    void startDispatch() {
        if (automatic) dispatch.register(List.of("LIVE","HISTORY"),settings.fixtureExpiresAt(),Duration.ofSeconds(1),
                () -> { inputs.reconcileHistoryObligations(); withdrawals.reconcile("LIVE"); withdrawals.reconcile("HISTORY");
                    if (incremental) states.expire(); },
                () -> ledger.witness("technical"),this::automate);
    }

    record CutRequest(UUID listing,Interval interval,LocalDate from,TechnicalInputs.Cut cut,UUID predecessor,Source source) {}
    record Details(String scope,TechnicalInputs.Series series,TechnicalInputs.Cut cut,LocalDate historyFrom,int expected,int unavailable,
                   List<Result> calculations,Microstructure.View snapshot) {}

    @GetMapping("/definitions")
    ResponseEntity<?> definitions(HttpServletRequest request) {
        authorise(request,false);
        return response(java.util.Map.of("version","SNT04-3","configuration",settings.windows(),
                "definitions",Arrays.stream(TechnicalMetric.values()).map(m->m.definition).toList()));
    }

    @PostMapping("/cuts")
    ResponseEntity<?> calculate(HttpServletRequest request) throws IOException {
        authorise(request,true);
        if(!limit.tryAcquire())return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            byte[] bytes=request.getInputStream().readNBytes(8193);
            if(bytes.length>8192)throw new IllegalArgumentException("Technical request too large");
            var command=ReferenceFormat.mapper().readValue(bytes,CutRequest.class);
            if(command==null||command.listing()==null||command.interval()==null||command.cut()==null)throw new IllegalArgumentException("Incomplete technical request");
            check(command.cut().knowledge());
            command=bounded(command);
            return response(java.util.Map.of("revision",persist(command,null),"variant",variant(command)));
        } finally {limit.release();}
    }

    private CutRequest bounded(CutRequest command) {
        var source=command.source()==null?Source.HISTORICAL_PROXY:command.source();
        if (source==Source.SYNTHETIC_FIXTURE) throw new IllegalArgumentException("Unsupported persisted technical source");
        var day=LocalDate.ofInstant(command.cut().market(),History.EXCHANGE_ZONE);
        int days=source==Source.LIVE_SNAPSHOT_BAR?liveHistoryDays:command.interval().daily()?dailyHistoryDays:historyDays;
        var from=command.from()==null?day.minusDays(days):command.from();
        return new CutRequest(command.listing(),command.interval(),from,command.cut(),command.predecessor(),source);
    }

    private record PreparedBars(TechnicalAssembly.Assembled assembled,TechnicalStateStore.Loaded previous,TechnicalEngine.State restored) {}

    private UUID persist(CutRequest command,CalculationDispatch.Work claim) {
        return persist(command,claim,false);
    }

    private UUID persist(CutRequest command,CalculationDispatch.Work claim,boolean liveRoot) {
        var prepared=assemblyTime.record(() -> stateReads.execute(ignored -> {
            var previous=liveRoot?meters.timer("sentinel.technical.checkpoint.restore").record(
                    () -> states.load(command.listing(),command.interval(),policy,command.cut())):null;
            TechnicalEngine.State restored=null;
            if (previous!=null) {
                try { restored=engine.restore(previous.saved().state()); }
                catch (IllegalArgumentException incompatible) {
                    meters.counter("sentinel.technical.checkpoint", "outcome","incompatible").increment();
                }
            }
            var assembled=inputs.bars(command.listing(),command.interval(),command.from(),command.cut(),command.source(),
                    restored==null?null:previous.saved().prefix());
            return new PreparedBars(assembled,previous,restored);
        }));
        var assembled=prepared.assembled();
        TechnicalStateStore.Saved state=null;
        List<Result> values;
        if (liveRoot) {
            boolean hit=assembled.reused()!=null;
            meters.counter("sentinel.technical.checkpoint", "outcome",hit?"hit":prepared.previous()==null?"initialize":"rebuild").increment();
            meters.counter("sentinel.technical.checkpoint.bars", "mode",hit?"suffix":"full").increment(assembled.bars().size());
            var accumulator=hit?prepared.restored():engine.start(assembled.series());
            if (hit) meters.timer("sentinel.technical.checkpoint.age").record(prepared.previous().age());
            values=mathematicsTime.record(() -> {
                for (var bar:assembled.bars()) if (command.cut().admits(bar)) accumulator.accept(bar);
                return accumulator.result(command.cut(),assembled.floatShares());
            });
            state=new TechnicalStateStore.Saved(assembled.prefix(command.from(),command.cut()),accumulator.checkpoint());
        } else {
            values=mathematicsTime.record(()->engine.batch(assembled.series(),assembled.bars(),command.cut(),assembled.floatShares()));
        }
        if (!assembled.latestComplete()) values=values.stream().map(value ->
                new Result(value.definition(),value.window(),null,com.zerored.sentinel.intelligence.Measures.Reason.INCOMPLETE_WINDOW)).toList();
        var snapshotRows=snapshotInputs(command,assembled);
        var snapshot=command.source()==Source.LIVE_SNAPSHOT_BAR&&command.interval()==Interval.MINUTE
                ? book(snapshotRows,command.cut()) : null;
        var expiry=java.util.stream.Stream.concat(
                    java.util.stream.Stream.of(assembled.retention(),settings.fixtureExpiresAt(),clock.instant().plus(settings.retention())),
                    snapshotRows.stream().map(row -> row.observation().retainUntil()))
                .min(Instant::compareTo).orElseThrow().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var draft=new CalculationLedger.Draft("technical",command.listing(),variant(command),
                command.cut().market(),command.cut().knowledge(),proof(assembled,snapshotRows),
                new Details("RETROSPECTIVE_SYNTHETIC",assembled.series(),command.cut(),command.from(),
                        assembled.expected(),assembled.withheld(),values,snapshot),command.predecessor(),expiry);
        var checkpoint=state;
        return publicationTime.record(()->{
            var id=checkpoint!=null?states.append(draft,claim,policy,checkpoint):
                    claim==null?ledger.append(draft):ledger.appendOperational(draft,claim);
            ledger.witnessRevision("technical",id);
            return id;
        });
    }

    private List<Microstructure.Visible> snapshotInputs(CutRequest command,TechnicalAssembly.Assembled assembled) {
        if (command.source()!=Source.LIVE_SNAPSHOT_BAR||command.interval()!=Interval.MINUTE) return List.of();
        return inputs.observations(assembled.series().security(),command.listing(),command.cut()).stream()
                .filter(row -> assembled.edition().equals(row.observation().referenceEdition())).toList();
    }

    private List<String> proof(TechnicalAssembly.Assembled assembled,List<Microstructure.Visible> snapshotRows) {
        var refs=new ArrayList<String>();
        refs.add("authority/"+assembled.edition());
        refs.add("technical-config/"+settings.bookMaxAge()+"/"+settings.maximumBars()+"/"+settings.retention());
        if (settings.annualization()!=null) {
            var annual=settings.annualization();
            refs.add("annualization/"+annual.edition()+"/"+annual.sessionsPerYear()+"/"+annual.regularSessionMinutes());
        }
        refs.addAll(assembled.actions());
        refs.add("coverage/"+assembled.expected()+"/"+assembled.withheld()+"/"+assembled.latestComplete());
        // One head plus coverage metadata must fit the calculation ledger bound.
        refs.addAll(assembled.revisions());
        snapshotRows.forEach(row -> refs.add("observation/"+row.observation().id()));
        return List.copyOf(refs);
    }

    private CalculationDispatch.Completion automate(CalculationDispatch.Work work) {
        Interval interval;
        Source source;
        if ("LIVE".equals(work.kind())) {
            int minutes=Integer.parseInt(work.variant());
            interval=switch(minutes) {
                case 1 -> Interval.MINUTE;
                case 5 -> Interval.FIVE_MINUTES;
                case 15 -> Interval.FIFTEEN_MINUTES;
                default -> throw new IllegalArgumentException("Invalid live candle interval");
            };
            if (work.repair()==null) {
                var input=candles.witnessedObservation(work.source());
                if (!input.instrument().listingId().equals(work.subject())) throw new IllegalArgumentException("Live listing mismatch");
                var bucket=com.zerored.sentinel.market.CandleMath.bucket(input.session(),input.quote().exchangeAt(),minutes);
                if (!bucket.to().equals(work.market())) throw new IllegalArgumentException("Live bucket mismatch");
                candleTime.record(()->candles.rebuild(input,Set.of(minutes),ReferenceFormat.now(clock),maximumSnapshots));
            }
            source=Source.LIVE_SNAPSHOT_BAR;
        } else {
            interval=Interval.valueOf(work.variant());
            source=Source.HISTORICAL_PROXY;
        }
        var sweep=ledger.beginRepair(work,"technical");
        var known=sweep.before();
        if (known.isAfter(ReferenceFormat.now(clock))) throw new IllegalStateException("Technical repair cut is ahead of the host clock");
        var root=bounded(new CutRequest(work.subject(),interval,null,new TechnicalInputs.Cut(work.market(),known),null,source));
        var day=LocalDate.ofInstant(work.market().minusNanos(1000),History.EXCHANGE_ZONE);
        var rootSpan=sweep.cursor()==null&&!interval.daily()?inputs.completedSpan(day,known):null;
        if (sweep.cursor()==null&&!work.background()) persist(root,work,incremental&&source==Source.LIVE_SNAPSHOT_BAR);
        if (rootSpan!=null&&(source==Source.HISTORICAL_PROXY||work.background())) {
            persistRatios(work,source,day,rootSpan,known);
        }
        var changed=source==Source.LIVE_SNAPSHOT_BAR?work.market()
                :work.dirtyFrom()!=null?work.dirtyFrom():inputs.historyChangedSince(work.source());
        var changedDay=LocalDate.ofInstant(changed.minusNanos(1000),History.EXCHANGE_ZONE);
        var lastChangedDay=LocalDate.ofInstant(work.market().minusNanos(1000),History.EXCHANGE_ZONE);
        var affected=ledger.technicalRepairs(work.subject(),interval.name(),source.name(),policy,changedDay,lastChangedDay,
                changed,!interval.daily(),sweep,repairPageSize+1);
        if (source==Source.LIVE_SNAPSHOT_BAR&&!work.background()) {
            if (rootSpan!=null||affected.stream().anyMatch(repair ->
                    !repair.cursor().market().equals(root.cut().market())||!repair.historyFrom().equals(root.from())
                            ||repair.cursor().variant().startsWith("SESSION_RV_RATIO/"))) {
                dispatch.deferLiveRepair(work);
                return CalculationDispatch.Completion.CHECKPOINTED;
            }
            return CalculationDispatch.Completion.ACKNOWLEDGE;
        }
        int repaired=0;
        int unavailable=0;
        for (var repair : affected.subList(0,Math.min(affected.size(),repairPageSize))) {
            try {
                if (repair.cursor().variant().startsWith("SESSION_RV_RATIO/")) {
                    var span=inputs.completedSpan(repair.historyFrom(),known);
                    if (span==null||!span.to().equals(repair.cursor().market())) {
                        throw new IllegalArgumentException("Prior ratio session is no longer qualified");
                    }
                    persistRatios(work,source,repair.historyFrom(),span,known);
                } else {
                    if (repair.cursor().market().equals(root.cut().market())&&repair.historyFrom().equals(root.from())) continue;
                    var command=new CutRequest(work.subject(),interval,repair.historyFrom(),
                            new TechnicalInputs.Cut(repair.cursor().market(),known),null,source);
                    persist(command,work);
                }
                repaired++;
            } catch (IllegalArgumentException sourceUnavailable) {
                unavailable++;
                ledger.invalidate("technical",work.subject(),repair.cursor(),sweep.before(),work);
            }
        }
        if (affected.size()>repairPageSize) {
            dispatch.continueAfter(work,affected.get(repairPageSize-1).cursor(),repaired,unavailable);
        } else {
            dispatch.finishRepairPage(work,repaired,unavailable);
        }
        return CalculationDispatch.Completion.CHECKPOINTED;
    }

    private record Ratios(Source source,TechnicalInputs.Cut cut,List<Result> calculations) {}

    private void persistRatios(CalculationDispatch.Work work,Source source,LocalDate day,
                               TechnicalAssembly.SessionSpan span,Instant known) {
        var cut=new TechnicalInputs.Cut(span.to(),known);
        var grids=ratioInputs(work.subject(),source,day,cut);
        var result=SessionVarianceRatios.calculate(grids.get(0).bars(),grids.get(1).bars(),grids.get(2).bars(),
                span.from(),span.to(),cut);
        var expiry=java.util.stream.Stream.concat(grids.stream().map(TechnicalAssembly.Assembled::retention),
                java.util.stream.Stream.of(work.retainUntil())).min(Instant::compareTo).orElseThrow();
        var id=ledger.appendOperational(new CalculationLedger.Draft("technical",work.subject(),ratioVariant(source,day),span.to(),
                known,ratioProof(grids),new Ratios(source,cut,result),null,expiry),work);
        ledger.witnessRevision("technical",id);
    }

    private List<TechnicalAssembly.Assembled> ratioInputs(UUID listing,Source source,LocalDate day,TechnicalInputs.Cut cut) {
        return java.util.stream.Stream.of(Interval.MINUTE,Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES)
                .map(interval -> inputs.bars(listing,interval,day,cut,source)).toList();
    }

    private List<String> ratioProof(List<TechnicalAssembly.Assembled> grids) {
        var refs=new ArrayList<String>();
        for (var grid:grids) {
            refs.add("authority/"+grid.series().interval()+"/"+grid.edition());
            refs.addAll(grid.actions());
            grid.bars().forEach(bar -> refs.add(bar.revision()));
        }
        return List.copyOf(refs);
    }

    @GetMapping("/ratios")
    ResponseEntity<?> ratios(HttpServletRequest request,@RequestParam UUID listing,@RequestParam Source source,
                             @RequestParam Instant market,@RequestParam Instant knownBefore) {
        authorise(request,false);
        check(knownBefore);
        if(source==Source.SYNTHETIC_FIXTURE)throw new IllegalArgumentException("Unsupported persisted technical source");
        var day=LocalDate.ofInstant(market.minusNanos(1000),History.EXCHANGE_ZONE);
        if(!limit.tryAcquire())return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            var revision=ledger.read("technical",listing,ratioVariant(source,day),market,knownBefore);
            if(revision==null)return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
            var mapper=ReferenceFormat.mapper();
            var current=ratioProof(ratioInputs(listing,source,day,new TechnicalInputs.Cut(market,knownBefore)));
            if (!mapper.valueToTree(current).equals(mapper.readTree(revision.inputIds()))) {
                return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
            }
            return response(java.util.Map.of("id",revision.id(),"payload",mapper.readTree(revision.payload()),
                    "inputs",mapper.readTree(revision.inputIds())));
        } catch (IllegalArgumentException unavailable) {
            return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        } finally {
            limit.release();
        }
    }

    private String ratioVariant(Source source,LocalDate day) {
        return "SESSION_RV_RATIO/"+source.name()+"/"+day+"/"+policy;
    }

    @PostMapping("/corrections")
    ResponseEntity<?> rebuild(HttpServletRequest request,@RequestParam String superseded,@RequestParam Instant knownBefore,
                              @RequestParam(defaultValue="10") int maximum) {
        authorise(request,true);
        check(knownBefore);
        if(maximum<1||maximum>50)throw new IllegalArgumentException("Invalid repair batch size");
        if(!limit.tryAcquire())return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            var affected=ledger.impacted("technical",superseded,maximum);
            var rebuilt=new java.util.ArrayList<UUID>();
            for(var impact:affected) {
                var old=ReferenceFormat.mapper().readValue(impact.payload(),Details.class);
                var command=new CutRequest(impact.subject(),old.series().interval(),old.historyFrom(),
                        new TechnicalInputs.Cut(impact.marketCut(),knownBefore),impact.id(),old.series().source());
                rebuilt.add(persist(command,null));
            }
            return response(java.util.Map.of("rebuilt",rebuilt,"possiblyMore",affected.size()==maximum));
        } finally {limit.release();}
    }

    @GetMapping("/cuts")
    ResponseEntity<?> read(HttpServletRequest request,@RequestParam UUID listing,@RequestParam Interval interval,
                           @RequestParam Instant market,@RequestParam Instant knownBefore,
                           @RequestParam(required=false) LocalDate from,@RequestParam(required=false) Source source) {
        authorise(request,false);check(knownBefore);
        if(!limit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            var requested=bounded(new CutRequest(listing,interval,from,new TechnicalInputs.Cut(market,knownBefore),null,source));
            var revision=ledger.read("technical",listing,variant(requested),market,knownBefore);
            if (revision==null || !currentProof(requested,revision)) {
                return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
            }
            return response(java.util.Map.of("id",revision.id(),"knownAt",revision.knownAt(),
                    "payload",ReferenceFormat.mapper().readTree(revision.payload()),"inputs",ReferenceFormat.mapper().readTree(revision.inputIds()),
                    "predecessor",java.util.Optional.ofNullable(revision.predecessor()).stream().toList()));
        } finally {
            limit.release();
        }
    }

    public java.util.Map<String,CalculationLedger.Revision> companyFeatures(UUID listing,Instant market,Instant knowledge,java.util.Map<String,String> reasons) {
        var output=new java.util.LinkedHashMap<String,CalculationLedger.Revision>();
        for (var interval:List.of(Interval.MINUTE,Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES)) {
            var selected=ledger.companyCuts("technical",listing,interval.name()+"/LIVE_SNAPSHOT_BAR/",market,knowledge,1);
            if (selected.isEmpty()) { reasons.put(interval.name(),"NO_WITNESSED_CUT"); continue; }
            var candidate=selected.getFirst();
            if (candidate.market().isBefore(market.minus(interval.duration()))) {
                reasons.put(interval.name(),"STALE_CUT");
                continue;
            }
            reasons.put(interval.name(),"REVISION_UNAVAILABLE");
            var revision=ledger.read("technical",listing,candidate.variant(),candidate.market(),knowledge);
            if (revision==null) continue;
            var prior=ReferenceFormat.mapper().readValue(revision.payload(),Details.class);
            var requested=new CutRequest(listing,interval,prior.historyFrom(),new TechnicalInputs.Cut(candidate.market(),knowledge),
                    null,Source.LIVE_SNAPSHOT_BAR);
            if (variant(requested).equals(candidate.variant())&&currentProof(requested,revision)) {
                output.put(interval.name(),revision);
                reasons.put(interval.name(),"QUALIFIED");
            } else reasons.put(interval.name(),"SOURCE_PROOF_CHANGED");
        }
        return java.util.Map.copyOf(output);
    }

    private boolean currentProof(CutRequest requested,CalculationLedger.Revision result) {
        try {
            var assembled=inputs.bars(requested.listing(),requested.interval(),requested.from(),requested.cut(),requested.source());
            var mapper=ReferenceFormat.mapper();
            return mapper.valueToTree(proof(assembled,snapshotInputs(requested,assembled))).equals(mapper.readTree(result.inputIds()));
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    @org.springframework.web.bind.annotation.DeleteMapping("/fixture-evidence/{kind}/{id}")
    ResponseEntity<?> withdrawEvidence(HttpServletRequest request,
            @org.springframework.web.bind.annotation.PathVariable com.zerored.sentinel.intelligence.SourceWithdrawals.Kind kind,
            @org.springframework.web.bind.annotation.PathVariable UUID id) {
        authorise(request,true);
        if (!limit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            return (withdrawals.withdraw(kind,id)?ResponseEntity.noContent():ResponseEntity.notFound())
                    .cacheControl(CacheControl.noStore()).build();
        } finally { limit.release(); }
    }

    public record IndexAnchor(String source,UUID authority,String index,String calendar,UUID revision,
                              Instant observed,Instant known,Instant expires,java.math.BigDecimal points) {}

    public IndexAnchor indexAnchor(Instant market,Instant knowledge,int maxAgeSeconds) {
        return benchmark.anchor(market,knowledge,maxAgeSeconds);
    }

    @PostMapping("/benchmark-observations")
    ResponseEntity<?> admitBenchmark(HttpServletRequest request) throws IOException {
        authorise(request,true);
        if (!limit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            byte[] bytes=request.getInputStream().readNBytes(4097);
            if (bytes.length>4096) throw new IllegalArgumentException("Benchmark fixture body exceeds limit");
            var id=benchmark.admit(ReferenceFormat.mapper().readValue(bytes,BenchmarkStore.Input.class));
            return response(java.util.Map.of("id",id));
        } finally { limit.release(); }
    }

    @GetMapping("/benchmark-comparison")
    ResponseEntity<?> benchmarkComparison(HttpServletRequest request,@RequestParam UUID listing,
                                            @RequestParam Interval interval,@RequestParam Instant market,
                                            @RequestParam Instant knownBefore) {
        authorise(request,false);
        check(knownBefore);
        if (!limit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            var cut=new TechnicalInputs.Cut(market,knownBefore);
            var requested=bounded(new CutRequest(listing,interval,null,cut,null,Source.LIVE_SNAPSHOT_BAR));
            return response(stateReads.execute(ignored -> {
                var assembled=inputs.bars(listing,interval,requested.from(),cut,requested.source());
                return benchmark.compare(assembled.bars(),interval,cut,settings.windows());
            }));
        } finally { limit.release(); }
    }

    @GetMapping("/book")
    ResponseEntity<?> book(HttpServletRequest request,@RequestParam UUID security,@RequestParam Instant market,
                           @RequestParam Instant knownBefore) {
        authorise(request,false);check(knownBefore);
        var cut=new TechnicalInputs.Cut(market,knownBefore);
        return response(book(inputs.observations(security,null,cut),cut));
    }

    private Microstructure.View book(List<Microstructure.Visible> rows,TechnicalInputs.Cut cut) {
        return Microstructure.inspect(rows.isEmpty()?null:rows.getFirst(),rows.size()<2?null:rows.getLast(),
                cut,settings.bookMaxAge());
    }

    private String variant(CutRequest command) {
        return variant(command,policy);
    }

    private static String variant(CutRequest command,String policy) {
        return command.interval().name()+"/"+command.source().name()+"/"+command.from()+"/"+policy;
    }
    private void authorise(HttpServletRequest request,boolean write) {
        FixtureAccess.require(request,write?settings.operatorBearer():settings.readBearer(),settings.fixtureExpiresAt(),clock);
    }
    private void check(Instant cutoff) {
        if(!ReferenceFormat.instant(cutoff)||cutoff.isAfter(ReferenceFormat.now(clock)))throw new IllegalArgumentException("Invalid knowledge cutoff");
    }
    private static ResponseEntity<?> response(Object value) {return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}

    @ExceptionHandler({IllegalArgumentException.class,IOException.class,tools.jackson.core.JacksonException.class})
    ResponseEntity<?> invalid() {return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(java.util.Map.of("error","TECHNICAL_INPUT_UNQUALIFIED"));}
}
