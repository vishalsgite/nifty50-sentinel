package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import com.zerored.sentinel.intelligence.gmie.CompanyIntelligence;
import com.zerored.sentinel.intelligence.gmie.ForecastHorizon;
import com.zerored.sentinel.intelligence.gmie.GmieProgress;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketCalendar.Window;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQuery.Response;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.technical.TechnicalController;
import com.zerored.sentinel.technical.TechnicalSettings;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.reference.ReferenceData.Scope.SYNTHETIC;
import static com.zerored.sentinel.reference.ReferenceQuery.Status.AVAILABLE;

@Component
@ConditionalOnProperty(name={"sentinel.operational-qualification.enabled","sentinel.basket.enabled",
        "sentinel.operational-qualification.price-history-enabled"},havingValue="true")
final class OperationalPriceHistory {
    static final String VERSION="SNT11A-EXACT-PRICE-HISTORY-1";
    record Sample(String status, Instant expected, UUID revision, BigDecimal level, Instant known, String authority,
                  Instant expiry) {}
    record Signal(List<Double> newestFirstReturns, double ew) {}
    record History(UUID listing, UUID company, UUID issuer, UUID security, String isin, String sector,
                   String basis, String disposition, List<Sample> samples, Signal signal) {}
    record View(String version, String disposition, Instant decision, Instant inspectedAt, UUID approval,
                UUID edition, String referenceSha256, String calendarSha256, Instant sessionStart, Instant sessionEnd,
                String index, History benchmark, List<History> companies) {}
    record Read(int status, View body) {}

    private final OperationalCutScheduler owner;
    private final CompanyIntelligence companies;
    private final TechnicalController technical;
    private final ReferenceQueryService references;
    private final GmieProgress clock;
    private final MarketCalendar calendar;
    private final String calendarSha;
    private final Duration lookback;
    private final TransactionTemplate read;
    private final Semaphore limit=new Semaphore(1);
    private final MeterRegistry meters;

    OperationalPriceHistory(OperationalCutScheduler owner, CompanyIntelligence companies, TechnicalController technical,
                            TechnicalSettings settings, ReferenceQueryService references, GmieProgress clock, Environment env,
                            PlatformTransactionManager transactions, MeterRegistry meters) {
        int minutes=env.getProperty("sentinel.operational-qualification.price-history-max-age-minutes",Integer.class,15);
        ForecastCatalog.require(minutes>=1 && minutes<=60);
        this.owner=owner;
        this.companies=companies;
        this.technical=technical;
        this.references=references;
        this.clock=clock;
        this.meters=meters;
        this.lookback=Duration.ofMinutes(minutes);
        this.calendarSha=settings.calendarSha256();
        this.calendar=MarketCalendar.load(settings.calendarFile(),calendarSha);
        read=new TransactionTemplate(transactions);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setReadOnly(true);
        read.setTimeout(10);
    }

    Read inspect(Instant decision) {
        if (decision.getNano()!=0 || Math.floorMod(decision.getEpochSecond(),60)!=0) return new Read(400,null);
        if (!limit.tryAcquire()) return new Read(429,null);
        try {
            return meters.timer("sentinel.operational.price.history.read").record(() ->
                    read.execute(status -> assemble(decision)));
        } finally {
            limit.release();
        }
    }

    private Read assemble(Instant t) {
        Instant now=clock.now();
        if (!t.isBefore(now) || t.isBefore(now.minus(lookback))) return new Read(400,null);
        UUID approval=owner.historyApproval(now);
        if (approval==null) return new Read(404,null);
        var original=references.universe(new ReferenceQuery.Cut(SYNTHETIC,t,t));
        if (!qualified(original)) return absent("DECISION_REFERENCE_UNAVAILABLE",t,now,approval);
        var current=references.universe(new ReferenceQuery.Cut(SYNTHETIC,t,now));
        if (!sameSlice(original,current)) return absent("REFERENCE_CHANGED_OR_UNAVAILABLE",t,now,approval);
        var grid=grid(t);
        var from=grid.getFirst();
        var earliest=references.universe(new ReferenceQuery.Cut(SYNTHETIC,from,t));
        if (!sameSlice(original,earliest) || original.membership().effectiveFrom().isAfter(from)) {
            return absent("REFERENCE_BOUNDARY",t,now,approval);
        }
        var segment=calendar.windowsBetween(t.minus(Duration.ofDays(1)),t.plus(Duration.ofDays(1))).stream()
                .filter(w -> (w.phase()==Phase.CONTINUOUS || w.phase()==Phase.SPECIAL_CONTINUOUS)
                        && !from.isBefore(w.from()) && t.isBefore(w.to())).findFirst().orElse(null);
        if (segment==null || !calendar.qualifiedFor(SYNTHETIC,original.membership().calendar(),segment.from(),segment.to(),t,now)) {
            return absent("UNQUALIFIED_CONTINUOUS_WINDOW",t,now,approval);
        }
        var rows=new ArrayList<History>(50);
        for (Member member:original.data()) rows.add(cash(member,original,current,segment,grid,t,now));
        rows.sort(Comparator.comparing(History::listing));
        var index=benchmark(original.indexId(),grid,t,now);
        String state=index.signal()!=null && rows.stream().allMatch(h->h.signal()!=null)?"COMPLETE":"PARTIAL";
        return new Read(200,new View(VERSION,state,t,now,approval,original.provenance().editionId(),
                original.provenance().sha256(),calendarSha,segment.from(),segment.to(),original.indexId(),index,List.copyOf(rows)));
    }

    private History cash(Member member, Response<?> original, Response<?> current, Window segment, List<Instant> grid,
                         Instant decision, Instant now) {
        String disposition="UNQUALIFIED_PRICE_WINDOW";
        var samples=new ArrayList<Sample>(6);
        if (member.primaryListing().status()!=ReferenceData.ListingStatus.ACTIVE) disposition="LISTING_NOT_ACTIVE";
        else if (!actionFree(member,original.cut(),grid.getFirst(),decision)
                || !actionFree(member,current.cut(),grid.getFirst(),decision)) disposition="ACTION_CONTINUITY_UNPROVED";
        else {
            for (var expected:grid) {
                // The journal lookup is exclusive and PostgreSQL timestamps have microsecond precision.
                Instant upper=expected.plusNanos(1_000);
                var quote=companies.price(member,original,cut(upper,decision));
                if (quote==null || !expected.equals(quote.exchangeAt())) samples.add(missing("NO_EXACT_WITNESSED_QUOTE",expected));
                else if (!expected.equals(quote.lastTradeAt()) || !segment.from().equals(quote.from())
                        || !segment.to().equals(quote.to())) samples.add(missing("TRADE_OR_SESSION_MISMATCH",expected));
                else if (quote.durableAt().isBefore(expected) || !quote.durableAt().isBefore(decision) || !now.isBefore(quote.expires())) {
                    samples.add(missing("QUOTE_AUTHORITY_UNAVAILABLE",expected));
                } else {
                    var rechecked=companies.price(member,current,cut(upper,now));
                    if (rechecked==null || !quote.revision().equals(rechecked.revision())) {
                        samples.add(missing("QUOTE_REVISED_OR_WITHDRAWN",expected));
                    } else samples.add(new Sample("QUALIFIED",expected,quote.revision(),BigDecimal.valueOf(quote.paise(),2),
                            quote.durableAt(),quote.rights(),quote.expires()));
                }
            }
        }
        var signal=signal(samples);
        return new History(member.primaryListing().id(),member.companyId(),member.issuerId(),member.securityId(),member.isin(),
                member.sectorId(),"CASH_RAW",signal==null?disposition:"QUALIFIED",List.copyOf(samples),signal);
    }

    private History benchmark(String instrument, List<Instant> grid, Instant decision, Instant now) {
        var samples=new ArrayList<Sample>(6);
        for (var expected:grid) {
            // The benchmark store chooses the revision head, including an explicit withdrawal.
            Instant upper=expected.plusNanos(1_000);
            var point=technical.indexAnchor(upper,decision,1);
            if (point==null || !expected.equals(point.observed())) samples.add(missing("NO_EXACT_WITNESSED_INDEX",expected));
            else if (!instrument.equals(point.index()) || !calendarSha.equals(point.calendar()) || point.authority()==null
                    || point.points()==null || point.known().isBefore(expected) || !point.known().isBefore(decision) || !now.isBefore(point.expires())) {
                samples.add(missing("INDEX_AUTHORITY_OR_LEVEL_UNAVAILABLE",expected));
            } else {
                var rechecked=technical.indexAnchor(upper,now,1);
                if (rechecked==null || !point.revision().equals(rechecked.revision())) {
                    samples.add(missing("INDEX_REVISED_OR_WITHDRAWN",expected));
                } else samples.add(new Sample("QUALIFIED",expected,point.revision(),point.points(),point.known(),
                        point.source()+"/"+point.authority(),point.expires()));
            }
        }
        var signal=signal(samples);
        return new History(null,null,null,null,null,null,"INDEPENDENT_PRICE_INDEX",
                signal==null?"UNQUALIFIED_PRICE_WINDOW":"QUALIFIED",List.copyOf(samples),signal);
    }

    private boolean actionFree(Member member, ReferenceQuery.Cut cut, Instant from, Instant to) {
        var actions=references.actions(cut,member.securityId());
        if (actions.status()!=AVAILABLE || actions.data()==null) return false;
        var heads=new HashMap<UUID,ReferenceData.CorporateAction>();
        for (var action:actions.data()) if (action.publishedThrough().isBefore(cut.knownBefore())) {
            heads.merge(action.id(),action,(a,b) -> a.revision()>b.revision()?a:b);
        }
        return heads.values().stream().allMatch(a -> a.status()==ReferenceData.ActionStatus.WITHDRAWN ||
                a.effectiveAt()!=null && (a.effectiveAt().isBefore(from) || a.effectiveAt().isAfter(to)));
    }

    private static boolean qualified(Response<List<Member>> r) {
        return r.status()==AVAILABLE && r.qualification()==ReferenceQuery.Qualification.SYNTHETIC_FIXTURE
                && r.provenance()!=null && r.membership()!=null && r.data()!=null && r.data().size()==50
                && r.data().stream().map(m -> m.primaryListing().id()).distinct().count()==50;
    }

    private static boolean sameSlice(Response<List<Member>> a, Response<List<Member>> b) {
        return qualified(b) && a.provenance().editionId().equals(b.provenance().editionId())
                && a.membership().effectiveFrom().equals(b.membership().effectiveFrom())
                && Objects.equals(a.membership().effectiveTo(),b.membership().effectiveTo());
    }

    private static Read absent(String reason, Instant decision, Instant now, UUID approval) {
        return new Read(200,new View(VERSION,reason,decision,now,approval,null,null,null,null,null,null,null,List.of()));
    }

    private static CompanyIntelligence.Cut cut(Instant market, Instant knowledge) {
        return new CompanyIntelligence.Cut(CompanyIntelligence.Profile.MARKET_ONLY,market,knowledge,ForecastHorizon.M1);
    }

    static List<Instant> grid(Instant t) {
        var points=new ArrayList<Instant>(6);
        for (int i=5;i>=0;i--) points.add(t.minusSeconds(i*60L+2));
        return List.copyOf(points);
    }

    private static Sample missing(String status, Instant expected) {
        return new Sample(status,expected,null,null,null,null,null);
    }

    static Signal signal(List<Sample> samples) {
        if (samples.size()!=6 || samples.stream().anyMatch(p -> p.level()==null || p.level().signum()<=0
                || !Objects.equals(samples.getFirst().authority(),p.authority()))) return null;
        var returns=new ArrayList<Double>(5);
        for (int i=1;i<samples.size();i++) {
            var before=samples.get(i-1);
            var after=samples.get(i);
            if (!before.expected().plusSeconds(60).equals(after.expected())) return null;
            returns.add(after.level().divide(before.level(),MathContext.DECIMAL128).subtract(BigDecimal.ONE).doubleValue());
        }
        double ew=returns.getFirst();
        for (double next:returns.subList(1,returns.size())) ew=.6*ew+.4*next;
        return new Signal(List.copyOf(returns.reversed()),ew);
    }
}
