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
class TechnicalController {
    private final TechnicalSettings settings;
    private final CalculationLedger ledger;
    private final TechnicalAssembly inputs;
    private final TechnicalEngine engine;
    private final Clock clock;
    private final String policy;
    private final String previousPolicy;
    private final String legacyPolicy;
    private final CalculationDispatch dispatch;
    private final CandleRevisions candles;
    private final boolean automatic;
    private final int historyDays;
    private final int dailyHistoryDays;
    private final int maximumSnapshots;
    private final java.util.concurrent.Semaphore limit=new java.util.concurrent.Semaphore(2);

    TechnicalController(TechnicalSettings settings,SentinelSettings configuration,CalculationLedger ledger,
                        JdbcTemplate jdbc,ReferenceQueryService reference,Clock clock,CalculationDispatch dispatch,
                        CandleRevisions candles,@Value("${sentinel.calculations.technical:false}") boolean automatic,
                        @Value("${sentinel.calculations.history-days:20}") int historyDays,
                        @Value("${sentinel.calculations.daily-history-days:120}") int dailyHistoryDays,
                        @Value("${sentinel.calculations.maximum-snapshots:20000}") int maximumSnapshots) {
        this.settings=settings;this.ledger=ledger;this.clock=clock;
        var calendar=MarketCalendar.load(settings.calendarFile(),settings.calendarSha256());
        inputs=new TechnicalAssembly(jdbc,configuration.storage().schema(),reference,calendar,settings,clock);
        engine=new TechnicalEngine(settings.windows());
        var mapper=ReferenceFormat.mapper();
        tools.jackson.databind.node.ObjectNode previousWindows=mapper.valueToTree(settings.windows());
        previousWindows.remove("dailyVolatility");
        legacyPolicy=MarketNormalizer.digest(mapper.writeValueAsBytes(previousWindows));
        previousPolicy=MarketNormalizer.digest(mapper.writeValueAsBytes(
                List.of("SNT04-2",previousWindows,settings.calendarSha256(),"session-prefix-v1")));
        policy=MarketNormalizer.digest(mapper.writeValueAsBytes(
                List.of("SNT04-3",settings.windows(),settings.calendarSha256(),"session-prefix-v1","book-at-minute-close-v1")));
        this.dispatch=dispatch;
        this.candles=candles;
        this.automatic=automatic;
        if (historyDays<0||historyDays>366||dailyHistoryDays<1||dailyHistoryDays>366||maximumSnapshots<1||maximumSnapshots>200_000) {
            throw new IllegalArgumentException("Invalid technical dispatch bounds");
        }
        this.historyDays=historyDays;
        this.dailyHistoryDays=dailyHistoryDays;
        this.maximumSnapshots=maximumSnapshots;
    }

    @PostConstruct
    void startDispatch() {
        if (automatic) dispatch.register(List.of("LIVE","HISTORY"),settings.fixtureExpiresAt(),Duration.ofSeconds(1),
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
            return response(java.util.Map.of("revision",persist(command,false),"variant",variant(command)));
        } finally {limit.release();}
    }

    private CutRequest bounded(CutRequest command) {
        var source=command.source()==null?Source.HISTORICAL_PROXY:command.source();
        if (source==Source.SYNTHETIC_FIXTURE) throw new IllegalArgumentException("Unsupported persisted technical source");
        var day=LocalDate.ofInstant(command.cut().market(),History.EXCHANGE_ZONE);
        int days=source==Source.LIVE_SNAPSHOT_BAR?0:command.interval().daily()?dailyHistoryDays:historyDays;
        var from=command.from()==null?day.minusDays(days):command.from();
        return new CutRequest(command.listing(),command.interval(),from,command.cut(),command.predecessor(),source);
    }

    private UUID persist(CutRequest command,boolean operational) {
        var assembled=inputs.bars(command.listing(),command.interval(),command.from(),command.cut(),command.source());
        var values=engine.batch(assembled.series(),assembled.bars(),command.cut(),assembled.floatShares());
        if (!assembled.latestComplete()) values=values.stream().map(value ->
                new Result(value.definition(),value.window(),null,com.zerored.sentinel.intelligence.Measures.Reason.INCOMPLETE_WINDOW)).toList();
        var snapshotRows=command.source()==Source.LIVE_SNAPSHOT_BAR&&command.interval()==Interval.MINUTE
                ? inputs.observations(assembled.series().security(),command.listing(),command.cut()).stream()
                    .filter(row -> assembled.edition().equals(row.observation().referenceEdition())).toList()
                : List.<Microstructure.Visible>of();
        var snapshot=command.source()==Source.LIVE_SNAPSHOT_BAR&&command.interval()==Interval.MINUTE
                ? book(snapshotRows,command.cut()) : null;
        var expiry=java.util.stream.Stream.concat(
                    java.util.stream.Stream.of(assembled.retention(),settings.fixtureExpiresAt(),clock.instant().plus(settings.retention())),
                    snapshotRows.stream().map(row -> row.observation().retainUntil()))
                .min(Instant::compareTo).orElseThrow().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var refs=new ArrayList<String>();
        refs.add("authority/"+assembled.edition());
        refs.add("coverage/"+assembled.expected()+"/"+assembled.withheld()+"/"+assembled.latestComplete());
        // One head plus coverage metadata must fit the calculation ledger bound.
        assembled.bars().forEach(bar->refs.add(bar.revision()));
        snapshotRows.forEach(row -> refs.add("observation/"+row.observation().id()));
        var draft=new CalculationLedger.Draft("technical",command.listing(),variant(command),
                command.cut().market(),command.cut().knowledge(),List.copyOf(refs),
                new Details("RETROSPECTIVE_SYNTHETIC",assembled.series(),command.cut(),command.from(),
                        assembled.expected(),assembled.withheld(),values,snapshot),command.predecessor(),expiry);
        var id=operational?ledger.appendOperational(draft):ledger.append(draft);
        ledger.witness("technical");
        return id;
    }

    private void automate(CalculationDispatch.Work work) {
        var known=ReferenceFormat.now(clock);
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
            var input=candles.witnessedObservation(work.source());
            if (!input.instrument().listingId().equals(work.subject())) throw new IllegalArgumentException("Live listing mismatch");
            var bucket=com.zerored.sentinel.market.CandleMath.bucket(input.session(),input.quote().exchangeAt(),minutes);
            if (!bucket.to().equals(work.market())) throw new IllegalArgumentException("Live bucket mismatch");
            candles.rebuild(input,Set.of(minutes),known,maximumSnapshots);
            source=Source.LIVE_SNAPSHOT_BAR;
            known=ReferenceFormat.now(clock);
        } else {
            interval=Interval.valueOf(work.variant());
            source=Source.HISTORICAL_PROXY;
        }
        var root=bounded(new CutRequest(work.subject(),interval,null,new TechnicalInputs.Cut(work.market(),known),null,source));
        persist(root,true);
        var changed=source==Source.LIVE_SNAPSHOT_BAR?work.market():inputs.historyChangedSince(work.source());
        var changedDay=LocalDate.ofInstant(changed.minusNanos(1000),History.EXCHANGE_ZONE);
        var affected=ledger.technicalRepairs(work.subject(),interval.name(),source.name(),policy,changedDay,changed,known,1501);
        if (affected.size()>1500) throw new IllegalStateException("Calculation repair exceeds the bounded replay population");
        for (var repair : affected) {
            if (repair.marketCut().equals(root.cut().market()) && repair.historyFrom().equals(root.from())) continue;
            persist(new CutRequest(work.subject(),interval,repair.historyFrom(),
                    new TechnicalInputs.Cut(repair.marketCut(),known),null,source),true);
        }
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
                rebuilt.add(persist(command,false));
            }
            return response(java.util.Map.of("rebuilt",rebuilt,"possiblyMore",affected.size()==maximum));
        } finally {limit.release();}
    }

    @GetMapping("/cuts")
    ResponseEntity<?> read(HttpServletRequest request,@RequestParam UUID listing,@RequestParam Interval interval,
                           @RequestParam Instant market,@RequestParam Instant knownBefore,
                           @RequestParam(required=false) LocalDate from,@RequestParam(required=false) Source source) {
        authorise(request,false);check(knownBefore);
        ledger.witness("technical");
        var requested=bounded(new CutRequest(listing,interval,from,new TechnicalInputs.Cut(market,knownBefore),null,source));
        var revision=ledger.read("technical",listing,variant(requested),market,knownBefore);
        if (revision==null) {
            var previousFrom=from==null&&requested.source()==Source.HISTORICAL_PROXY&&interval.daily()
                    ? LocalDate.ofInstant(market,History.EXCHANGE_ZONE).minusDays(historyDays):requested.from();
            var previous=new CutRequest(requested.listing(),interval,previousFrom,requested.cut(),null,requested.source());
            revision=ledger.read("technical",listing,variant(previous,previousPolicy),market,knownBefore);
        }
        if (revision==null && source==null && from==null) {
            revision=ledger.read("technical",listing,interval.name()+"/"+legacyPolicy,market,knownBefore);
        }
        return revision==null?ResponseEntity.notFound().build():response(java.util.Map.of("id",revision.id(),"knownAt",revision.knownAt(),
                "payload",ReferenceFormat.mapper().readTree(revision.payload()),"inputs",ReferenceFormat.mapper().readTree(revision.inputIds()),
                "predecessor",java.util.Optional.ofNullable(revision.predecessor()).stream().toList()));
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
