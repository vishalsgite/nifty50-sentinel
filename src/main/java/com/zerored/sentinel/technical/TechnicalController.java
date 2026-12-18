package com.zerored.sentinel.technical;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.CalculationLedger;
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
    private final java.util.concurrent.Semaphore limit=new java.util.concurrent.Semaphore(2);

    TechnicalController(TechnicalSettings settings,SentinelSettings configuration,CalculationLedger ledger,
                        JdbcTemplate jdbc,ReferenceQueryService reference,Clock clock) {
        this.settings=settings;this.ledger=ledger;this.clock=clock;
        var calendar=MarketCalendar.load(settings.calendarFile(),settings.calendarSha256());
        inputs=new TechnicalAssembly(jdbc,configuration.storage().schema(),reference,calendar,settings,clock);
        engine=new TechnicalEngine(settings.windows());
        policy=MarketNormalizer.digest(ReferenceFormat.mapper().writeValueAsBytes(settings.windows()));
    }

    record CutRequest(UUID listing,Interval interval,LocalDate from,TechnicalInputs.Cut cut,UUID predecessor) {}
    record Details(String scope,TechnicalInputs.Series series,TechnicalInputs.Cut cut,LocalDate historyFrom,int expected,int unavailable,
                   List<Result> calculations) {}

    @GetMapping("/definitions")
    ResponseEntity<?> definitions(HttpServletRequest request) {
        authorise(request,false);
        return response(java.util.Map.of("version","SNT04-1","configuration",settings.windows(),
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
            return response(java.util.Map.of("revision",persist(command),"variant",variant(command.interval())));
        } finally {limit.release();}
    }

    private UUID persist(CutRequest command) {
            var assembled=inputs.bars(command.listing(),command.interval(),command.from(),command.cut());
            var values=engine.batch(assembled.series(),assembled.bars(),command.cut(),assembled.floatShares());
            if (!assembled.latestComplete()) values=values.stream().map(value ->
                    new Result(value.definition(),value.window(),null,com.zerored.sentinel.intelligence.Measures.Reason.INCOMPLETE_WINDOW)).toList();
            var expiry=java.util.stream.Stream.of(assembled.retention(),settings.fixtureExpiresAt(),clock.instant().plus(settings.retention()))
                    .min(Instant::compareTo).orElseThrow().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var id=ledger.append(new CalculationLedger.Draft("technical",command.listing(),variant(command.interval()),
                    command.cut().market(),command.cut().knowledge(),assembled.bars().stream().map(TechnicalInputs.Bar::revision).toList(),
                    new Details("RETROSPECTIVE_SYNTHETIC",assembled.series(),command.cut(),command.from(),assembled.expected(),assembled.withheld(),values),
                    command.predecessor(),expiry));
            ledger.witness("technical");
            return id;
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
                        new TechnicalInputs.Cut(impact.marketCut(),knownBefore),impact.id());
                rebuilt.add(persist(command));
            }
            return response(java.util.Map.of("rebuilt",rebuilt,"possiblyMore",affected.size()==maximum));
        } finally {limit.release();}
    }

    @GetMapping("/cuts")
    ResponseEntity<?> read(HttpServletRequest request,@RequestParam UUID listing,@RequestParam Interval interval,
                           @RequestParam Instant market,@RequestParam Instant knownBefore) {
        authorise(request,false);check(knownBefore);
        ledger.witness("technical");
        var revision=ledger.read("technical",listing,variant(interval),market,knownBefore);
        return revision==null?ResponseEntity.notFound().build():response(java.util.Map.of("id",revision.id(),"knownAt",revision.knownAt(),
                "payload",ReferenceFormat.mapper().readTree(revision.payload()),"inputs",ReferenceFormat.mapper().readTree(revision.inputIds()),
                "predecessor",java.util.Optional.ofNullable(revision.predecessor()).stream().toList()));
    }

    @GetMapping("/book")
    ResponseEntity<?> book(HttpServletRequest request,@RequestParam UUID security,@RequestParam Instant market,
                           @RequestParam Instant knownBefore) {
        authorise(request,false);check(knownBefore);
        var cut=new TechnicalInputs.Cut(market,knownBefore);
        var rows=inputs.observations(security,cut);
        return response(Microstructure.inspect(rows.isEmpty()?null:rows.getFirst(),rows.size()<2?null:rows.getLast(),
                cut,settings.bookMaxAge()));
    }

    private String variant(Interval interval) {return interval.name()+"/"+policy;}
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
