package com.zerored.sentinel.history;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.market.CandleMath;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.market.store.CandleRevisions;
import com.zerored.sentinel.reference.ReferenceData.CorporateAction;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.reference.ReferenceQuery.Status;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static com.zerored.sentinel.history.History.*;

@RestController
@RequestMapping("/api/v1/history")
@ConditionalOnProperty(prefix = "sentinel.history", name = "enabled", havingValue = "true")
class HistoryController {
    private final HistoryStore store;
    private final HistoricalPlanner planner;
    private final ReferenceQueryService reference;
    private final CandleRevisions live;
    private final MarketCalendar calendar;
    private final HistorySettings settings;
    private final Clock clock;

    record Envelope<T>(int schemaVersion, String scope, Instant knownBefore, boolean truncated, T data) {}
    record CandleView(Revision revision, String eligibility, HistoryAdjustments.Projection adjusted,
                      HistoricalReconciliation.Comparison live) {}
    record JobAccepted(UUID id) {}
    record Error(String code) {}
    private record Authority(UUID edition, List<CorporateAction> actions) {}

    HistoryController(HistoryStore store, HistoricalPlanner planner, ReferenceQueryService reference,
                      CandleRevisions live, MarketCalendar historicalCalendar, HistorySettings settings, Clock clock) {
        this.store = store;
        this.planner = planner;
        this.reference = reference;
        this.live = live;
        this.calendar = historicalCalendar;
        this.settings = settings;
        this.clock = clock;
    }

    @PostMapping("/jobs")
    ResponseEntity<Envelope<JobAccepted>> start(HttpServletRequest request) throws IOException {
        authorise(request,true);
        byte[] body = request.getInputStream().readNBytes(16_385);
        if (body.length > 16_384) throw new IllegalArgumentException("Historical request is too large");
        Plan plan = ReferenceFormat.mapper().readValue(body, Plan.class);
        var expiry = ReferenceFormat.now(clock).plus(settings.retention());
        if (expiry.isAfter(settings.fixtureExpiresAt())) expiry = settings.fixtureExpiresAt();
        var job = store.submit(plan,planner.plan(plan),settings.maximumWindows(),expiry);
        return entity(HttpStatus.ACCEPTED, new Envelope<>(1,"SYNTHETIC",plan.referenceKnownBefore(),false,new JobAccepted(job)));
    }

    @GetMapping("/jobs/{id}")
    ResponseEntity<Envelope<HistoryStore.JobStatus>> state(HttpServletRequest request,@PathVariable UUID id) {
        authorise(request,false);
        var status = store.status(id);
        if (status == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return entity(HttpStatus.OK,new Envelope<>(1,"SYNTHETIC",null,false,status));
    }

    @DeleteMapping("/jobs/{id}")
    ResponseEntity<Void> cancel(HttpServletRequest request,@PathVariable UUID id) {
        authorise(request,true);
        if (!store.cancel(id) && store.status(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/jobs/{id}/coverage")
    ResponseEntity<Envelope<List<HistoryStore.Report>>> coverage(HttpServletRequest request,@PathVariable UUID id,
            @RequestParam Instant knownBefore,@RequestParam(required = false) UUID after,
            @RequestParam(defaultValue = "250") int limit) {
        authorise(request,false);
        checkCut(knownBefore,limit);
        if (store.status(id) == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var rows = store.coverage(id,knownBefore,after,limit+1);
        return entity(HttpStatus.OK,new Envelope<>(1,"SYNTHETIC",knownBefore,rows.size() > limit,
                rows.stream().limit(limit).toList()));
    }

    @GetMapping("/candles")
    ResponseEntity<Envelope<List<CandleView>>> candles(HttpServletRequest request,@RequestParam UUID listing,
            @RequestParam Basis basis,@RequestParam Interval interval,@RequestParam LocalDate from,
            @RequestParam LocalDate toExclusive,@RequestParam Instant knownBefore,
            @RequestParam(required = false) Instant adjustmentAnchor,@RequestParam(defaultValue = "false") boolean compareLive,
            @RequestParam(defaultValue = "500") int limit) {
        authorise(request,false);
        checkCut(knownBefore,limit);
        checkDates(from,toExclusive);
        if (adjustmentAnchor != null && (!ReferenceFormat.instant(adjustmentAnchor) || adjustmentAnchor.isAfter(knownBefore))) {
            throw new IllegalArgumentException("Invalid adjustment anchor");
        }
        int endpointLimit = compareLive ? 50 : limit;
        if (limit > endpointLimit) throw new IllegalArgumentException("Live comparison is limited to 50 rows");
        var revisions = store.read("kite-fixture",basis,interval,listing,from,toExclusive,knownBefore,limit+1);
        var authority = new java.util.HashMap<UUID, Authority>();
        var values = revisions.stream().limit(limit).map(row -> {
            HistoryAdjustments.Projection projection = null;
            if (adjustmentAnchor != null) {
                var actions = authority.computeIfAbsent(row.security(), id -> authority(id,adjustmentAnchor,knownBefore));
                projection = HistoryAdjustments.splitAdjusted(row,actions.actions(),actions.edition(),adjustmentAnchor,knownBefore);
            }
            HistoricalReconciliation.Comparison comparison = compareLive ? compare(row,knownBefore) : null;
            String eligibility = basis == Basis.UNADJUSTED ? "SYNTHETIC_SOURCE"
                    : "SOURCE_ONLY_UNQUALIFIED_PRICE_BASIS";
            return new CandleView(row,eligibility,projection,comparison);
        }).toList();
        return entity(HttpStatus.OK,new Envelope<>(1,"SYNTHETIC",knownBefore,revisions.size() > limit,values));
    }

    @GetMapping("/daily-return")
    ResponseEntity<Envelope<HistoryAdjustments.CashReturn>> dailyReturn(HttpServletRequest request,@RequestParam UUID listing,
            @RequestParam LocalDate previous,@RequestParam LocalDate current,@RequestParam Instant knownBefore) {
        authorise(request,false);
        checkCut(knownBefore,2);
        if (!previous.isBefore(current)) throw new IllegalArgumentException("Invalid return session dates");
        LocalDate end = current.plusDays(1);
        checkDates(previous,end);
        if (ChronoUnit.DAYS.between(previous,end) > 10) throw new IllegalArgumentException("Daily pair exceeds horizon");
        var rows = store.read("kite-fixture",Basis.UNADJUSTED,Interval.DAILY,listing,previous,end,knownBefore,3);
        if (rows.size() != 2 || !rows.getFirst().tradeDate().equals(previous) || !rows.getLast().tradeDate().equals(current)
                || !adjacent(previous,current)) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "DAILY_SERIES_GAP_OR_CALENDAR_UNCERTAIN");
        var actions = authority(rows.getLast().security(),rows.getLast().bucketTo(),knownBefore);
        var result = HistoryAdjustments.dailyReturn(rows.getFirst(),rows.getLast(),actions.actions(),actions.edition(),knownBefore);
        return entity(HttpStatus.OK,new Envelope<>(1,"SYNTHETIC",knownBefore,false,result));
    }

    private boolean adjacent(LocalDate previous, LocalDate current) {
        for (LocalDate date = previous.plusDays(1); date.isBefore(current); date = date.plusDays(1)) {
            var phases = calendar.windowsBetween(date.atStartOfDay(EXCHANGE_ZONE).toInstant(),
                    date.plusDays(1).atStartOfDay(EXCHANGE_ZONE).toInstant());
            if (phases.isEmpty() || phases.stream().anyMatch(w -> w.phase() != Phase.HOLIDAY && w.phase() != Phase.CLOSED)) {
                return false;
            }
        }
        return true;
    }

    private Authority authority(UUID id,Instant at,Instant knownBefore) {
        var response = reference.actions(reference.cut(Scope.SYNTHETIC,at,knownBefore),id);
        return response.status() == Status.AVAILABLE ? new Authority(response.provenance().editionId(),response.data())
                : new Authority(null,List.of());
    }

    private HistoricalReconciliation.Comparison compare(Revision row,Instant cut) {
        var other = row.interval().daily() ? null : live.latestBefore(Scope.SYNTHETIC,row.security(),
                new CandleMath.Bucket((int)row.interval().duration().toMinutes(),row.bucketFrom(),row.bucketTo()),cut);
        return HistoricalReconciliation.compare(row,other);
    }

    private void checkCut(Instant cut,int limit) {
        if (!ReferenceFormat.instant(cut) || cut.isAfter(ReferenceFormat.now(clock)) || limit < 1 || limit > 2000) {
            throw new IllegalArgumentException("Invalid cut or limit");
        }
    }

    private static void checkDates(LocalDate from,LocalDate to) {
        if (from.getYear() < 1901 || to.getYear() > 2199 || !from.isBefore(to) || ChronoUnit.DAYS.between(from,to) > 366) {
            throw new IllegalArgumentException("Invalid historical dates");
        }
    }

    private void authorise(HttpServletRequest request,boolean operator) {
        var supplied = java.util.Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        var expected = operator ? settings.operatorBearer() : settings.readBearer();
        if (supplied.size() != 1 || !supplied.getFirst().startsWith("Bearer ")
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                supplied.getFirst().substring(7).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (!clock.instant().isBefore(settings.fixtureExpiresAt())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @ExceptionHandler({IllegalArgumentException.class, IOException.class, tools.jackson.core.JacksonException.class})
    ResponseEntity<Error> invalid() {
        return entity(HttpStatus.BAD_REQUEST,new Error("INVALID_HISTORY_REQUEST"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Error> rejected(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).cacheControl(CacheControl.noStore())
                .body(new Error(failure.getReason() == null ? failure.getStatusCode().toString() : failure.getReason()));
    }

    private static <T> ResponseEntity<T> entity(HttpStatus status,T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
