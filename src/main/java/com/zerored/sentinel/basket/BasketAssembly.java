package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.*;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.*;
import com.zerored.sentinel.reference.ReferenceData.*;
import com.zerored.sentinel.technical.*;
import com.zerored.sentinel.technical.TechnicalController.IndexAnchor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import static com.zerored.sentinel.basket.BasketState.*;
import static com.zerored.sentinel.reference.ReferenceQuery.Status.AVAILABLE;

@Service
@ConditionalOnProperty(name="sentinel.basket.enabled",havingValue="true")
public class BasketAssembly {
    private final CompanyIntelligence companies;
    private final AnchorPolicy policy;
    private final TechnicalController technical;
    private final TechnicalSettings settings;
    private final ReferenceQueryService references;
    private final MarketCalendar calendar;
    private final BasketMath.Policy math;
    private final int window, minimum;

    BasketAssembly(CompanyIntelligence companies,AnchorPolicy policy,TechnicalController technical,
                   TechnicalSettings settings,ReferenceQueryService references,SentinelSettings service,
                   @Value("${sentinel.basket.top-k:5}") int topK,
                   @Value("${sentinel.basket.flat:0}") BigDecimal flat,
                   @Value("${sentinel.basket.window:20}") int window,
                   @Value("${sentinel.basket.minimum:20}") int minimum) {
        this.companies=companies;
        this.policy=policy;
        this.technical=technical;
        this.references=references;
        this.settings=settings;
        calendar=MarketCalendar.load(settings.calendarFile(),settings.calendarSha256());
        math=new BasketMath.Policy(service.reference().expectedMembers(),topK,flat);
        require(math.size()==50 && !service.provider().liveEnabled() && !service.access().authoritativeReads()
                && minimum>=2 && minimum<=window && window<=60,"INVALID_SYNTHETIC_POLICY");
        this.window=window;
        this.minimum=minimum;
    }

    BasketState assemble(Request request,CompanySnapshots.Revision source,Instant now) {
        var snapshot=source.state();
        var cut=snapshot.cut();
        var t=request.start();
        var u=cut.market();
        var k=cut.knowledge();
        boolean enriched=request.profile()==Mode.GMIE_SYNTHETIC;
        require(enriched==(cut.profile()==Profile.GMIE_SYNTHETIC),"PROFILE_MISMATCH");
        require(grid(t)&&grid(u)&&t.isBefore(u)&&!t.isBefore(u.minus(Duration.ofDays(1))),"INVALID_GRID");
        var universe=references.universe(references.cut(Scope.SYNTHETIC,u,k));
        require(universe.status()==AVAILABLE&&universe.data().size()==math.size()
                &&universe.provenance().editionId().equals(snapshot.referenceEdition())
                &&universe.provenance().knownAt().isBefore(t)
                &&!universe.membership().effectiveFrom().isAfter(t),"MEMBERSHIP_CHANGE_OR_UNQUALIFIED");
        var windows=calendar.windowsBetween(u.minus(Duration.ofDays(1)),u.plus(Duration.ofDays(1))).stream()
                .filter(w->!w.from().plusSeconds(60).isAfter(t)&&!w.to().isBefore(u)
                        &&(w.phase()==Phase.CONTINUOUS||w.phase()==Phase.SPECIAL_CONTINUOUS)).toList();
        require(windows.size()==1,"NO_COMMON_SEGMENT");
        var segment=windows.getFirst();
        require(calendar.qualifiedFor(Scope.SYNTHETIC,universe.membership().calendar(),segment.from(),segment.to(),t,now),
                "CALENDAR_UNQUALIFIED");
        int age=policy.seconds(cut.horizon());
        require(snapshot.coverage().anchorSeconds()==age,"ANCHOR_POLICY_CHANGED");
        var config=new Settings(math,age,window,minimum,"SYNTHETIC_CASH_PRICE_INDEX_FACTOR_ONE_V1");
        var authority=universe.membership().weights();
        var weights=authority.reference();
        var tier=BasketMath.Tier.D;
        if (authority.status()==AVAILABLE&&"SYNTHETIC_CASH".equals(weights.priceBasis())
                &&weights.publishedThrough().isBefore(t)&&weights.observedThrough().isBefore(t)) {
            if (weights.basis()==WeightBasis.EXACT_FREE_FLOAT)
                tier=weights.divisor()!=null?BasketMath.Tier.A:BasketMath.Tier.B;
            else if (weights.basis()==WeightBasis.ROUNDED_PUBLISHED&&weights.precision()!=null) tier=BasketMath.Tier.C;
        }
        var linked=new HashMap<UUID,Company>();
        for (var row:snapshot.companies()) linked.put(row.listing(),row);
        var inputs=new ArrayList<BasketMath.Input>();
        var lineage=new ArrayList<Lineage>();
        var counts=new TreeMap<String,Population>();
        var allowed=new HashSet<>(List.of("membership","observed","anchor","MINUTE","FIVE_MINUTES",
                "FIFTEEN_MINUTES","marketInputs"));
        if (request.profile()!=Mode.MARKET_ONLY) allowed.add("financial");
        if (enriched) allowed.addAll(List.of("direct","sector","crossPlanCoherent"));
        snapshot.coverage().dimensions().forEach((key,value)->{
            if (allowed.contains(key)) counts.put(key,value);
        });
        var times=new Times(snapshot.retainUntil(),settings.fixtureExpiresAt());
        var left=technical.indexAnchor(t,k,age);
        var right=technical.indexAnchor(u,k,age);
        var startLevel=level(left,now,times);
        var endLevel=level(right,now,times);
        var startCut=new Cut(cut.profile(),t,k,cut.horizon());
        Instant earliest=t.minusSeconds(60L*(window-1));
        boolean panelAllowed=!earliest.isBefore(segment.from().plusSeconds(60))
                &&!earliest.isBefore(universe.membership().effectiveFrom())&&universe.provenance().knownAt().isBefore(earliest);
        for (var m:universe.data()) {
            var listing=m.primaryListing().id();
            var c=linked.get(listing);
            require(c!=null&&c.company().equals(m.companyId())&&c.security().equals(m.securityId())
                    &&c.issuer().equals(m.issuerId())&&c.isin().equals(m.isin())&&c.sector().equals(m.sectorId())
                    &&m.primaryListing().status()==ListingStatus.ACTIVE,"IDENTITY_OR_LISTING_CHANGED");
            var changes=references.actions(universe.cut(),m.securityId());
            require(changes.status()==AVAILABLE,"ACTION_AUTHORITY_MISSING");
            var heads=new HashMap<UUID,CorporateAction>();
            for (var action:changes.data()) if (action.publishedThrough().isBefore(k))
                heads.merge(action.id(),action,(a,b)->a.revision()>b.revision()?a:b);
            for (var action:heads.values()) {
                if (action.status()==ActionStatus.WITHDRAWN) continue;
                require(action.effectiveAt()!=null,"UNRESOLVED_ACTION");
                if (action.effectiveAt().isAfter(u)) continue;
                if (!action.effectiveAt().isBefore(earliest)) panelAllowed=false;
                require(action.effectiveAt().isBefore(t),"ACTION_CROSSING");
                if (weights.observedThrough()!=null&&action.effectiveAt().isAfter(weights.observedThrough())) tier=BasketMath.Tier.D;
            }
            var from=companies.price(m,universe,startCut);
            var to=c.price();
            var a=anchor(startCut,from,segment,times);
            var b=anchor(cut,to,segment,times);
            var p=m.position();
            var feature=c.technical().get("MINUTE");
            Map<String,BigDecimal> signals=feature==null||!feature.market().equals(u)?Map.of():feature.participation();
            inputs.add(new BasketMath.Input(listing,c.sector(),amount(from,a),amount(to,b),
                    p==null?null:p.sharesOutstanding(),p==null?null:p.investibleWeightFactor(),BigDecimal.ONE,
                    p==null?null:p.fraction(),p==null?null:p.anchorPrice(),BasketMath.Crossing.NONE,null,
                    signals.get("interval_volume"),signals.get("interval_rvol")));
            lineage.add(new Lineage(c.company(),c.issuer(),c.security(),c.isin(),listing,c.sector(),from,to,a,b,c.technical(),
                    request.profile()==Mode.MARKET_ONLY?List.of():c.financial(),
                    enriched?c.direct():null,enriched?c.sectorIntelligence():null));
        }
        var result=BasketMath.evaluate(math,tier,inputs,weights.divisor(),startLevel,endLevel);
        var panelIds=new ArrayList<UUID>();
        var matrix=panelAllowed&&t.plusSeconds(60).equals(u)&&"EXACT".equals(result.status())
                ?panel(universe,cut,result,segment,age,times,panelIds,now):Dependence.withheld("NO_COMPATIBLE_WINDOW",0);
        int eligible=0;
        BigDecimal covered=BigDecimal.ZERO;
        boolean knownWeights=authority.status()==AVAILABLE;
        for (var row:lineage) {
            if (!"ELIGIBLE".equals(row.startStatus())||!"ELIGIBLE".equals(row.endStatus())) continue;
            if (row.technical().size()!=3||row.technical().values().stream().anyMatch(f->f.numerical()==0)) continue;
            eligible++;
            var w=linked.get(row.listing()).weight();
            if (w==null) knownWeights=false;
            else covered=covered.add(w);
        }
        counts.put("intervalMarketInputs",new Population(eligible,knownWeights?covered:null));
        boolean full=eligible==math.size()&&"EXACT".equals(result.status())&&left.known().isBefore(t)&&right.known().isBefore(u);
        counts.put("fullObservedBasket",new Population(full?eligible:0,knownWeights?(full?covered:BigDecimal.ZERO):null));
        String context=switch(request.profile()) {
            case MARKET_ONLY -> "MARKET_ONLY";
            case FINANCIAL -> counts.get("financial").count()==math.size()?"FINANCIAL_REFERENCES":"PARTIAL_FINANCIAL";
            case GMIE_SYNTHETIC -> !cut.horizon().supportedByGmie()?"UNSUPPORTED_HORIZON":
                    counts.get("direct").count()!=math.size()||counts.get("sector").count()!=math.size()
                            ?"PARTIAL_INTELLIGENCE":"CROSS_PLAN_COHERENCE_UNPROVEN";
        };
        return new BasketState(BasketMath.VERSION,request.profile(),source.id(),source.available(),cut,t,snapshot.referenceEdition(),
                universe.provenance().sha256(),snapshot.taxonomy(),snapshot.taxonomyVersion(),settings.calendarSha256(),
                weights,config,times.until,left,right,skew(lineage,true,left),skew(lineage,false,right),
                Map.copyOf(counts),participation(lineage,result,u),List.copyOf(lineage),result,matrix,List.copyOf(panelIds),context,"HISTORICAL_OBSERVATION_ONLY","CLOSING_MINUTE");
    }

    private Map<String,Participation> participation(List<Lineage> rows,BasketMath.Result result,Instant market) {
        var output=new TreeMap<String,Participation>();
        var weights=new HashMap<UUID,BigDecimal>();
        for (var name:result.companies()) weights.put(name.input().listing(),name.weight());
        for (String key:List.of("momentum","sma_distance")) {
            var periods=key.equals("momentum")?settings.momentum():settings.averages();
            for (int period:periods) {
                String signal=key+"/"+period;
                int[] counts=new int[3];
                BigDecimal[] mass={BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO};
                boolean known=!weights.containsValue(null);
                for (var row:rows) {
                    var minute=row.technical().get("MINUTE");
                    if (minute==null||!minute.market().equals(market)||!"ELIGIBLE".equals(row.endStatus())) continue;
                    var number=minute.participation().get(signal);
                    if (number==null) continue;
                    int i=1+number.signum();
                    counts[i]++;
                    if (known) mass[i]=mass[i].add(weights.get(row.listing()));
                }
                output.put(signal,new Participation(counts[0]+counts[1]+counts[2],counts[2],counts[0],counts[1],
                        known?mass[0].add(mass[1]).add(mass[2]):null,known?mass[2]:null,
                        known?mass[0]:null,known?mass[1]:null));
            }
        }
        return Map.copyOf(output);
    }

    boolean retained(BasketState state,Instant now) {
        if (!now.isBefore(settings.fixtureExpiresAt())||!state.calendarHash().equals(settings.calendarSha256())) return false;
        var bound=state.policy().maxAgeSeconds();
        var known=state.cut().knowledge();
        return sameRevision(state.indexStart(),technical.indexAnchor(state.start(),known,bound))
                &&sameRevision(state.indexEnd(),technical.indexAnchor(state.cut().market(),known,bound));
    }

    private static boolean sameRevision(IndexAnchor saved,IndexAnchor current) {
        return saved==null||current!=null&&saved.revision().equals(current.revision())&&saved.known().equals(current.known());
    }

    private Dependence.Matrix panel(ReferenceQuery.Response<List<Member>> universe,Cut cut,BasketMath.Result result,
                                     MarketCalendar.Window segment,int age,Times times,List<UUID> ids,Instant now) {
        var exposure=new TreeMap<UUID,Double>();
        var groups=new TreeMap<UUID,String>();
        for (var name:result.companies()) {
            exposure.put(name.input().listing(),name.weight().multiply(result.reconstructedStart()).doubleValue());
            groups.put(name.input().listing(),name.input().sector());
        }
        var samples=new ArrayList<Dependence.Sample>();
        var previous=new HashMap<UUID,Integer>();
        BigDecimal index=null;
        String basis=universe.provenance().sha256()+"/"+settings.calendarSha256();
        for (int i=0;i<=window;i++) {
            var at=cut.market().minusSeconds(i*60L);
            var slice=new Cut(cut.profile(),at,cut.knowledge(),cut.horizon());
            var anchor=technical.indexAnchor(at,cut.knowledge(),age);
            var level=level(anchor,now,times);
            if (level==null) break;
            var values=new HashMap<UUID,Integer>();
            var refs=new ArrayList<UUID>();
            refs.add(anchor.revision());
            for (var m:universe.data()) {
                var quote=companies.price(m,universe,slice);
                if (!"ELIGIBLE".equals(anchor(slice,quote,segment,times))) break;
                values.put(m.primaryListing().id(),quote.paise());
                refs.add(quote.revision());
            }
            if (values.size()!=math.size()) break;
            ids.addAll(refs);
            if (index!=null) {
                var returns=new HashMap<UUID,Double>();
                for (var key:groups.keySet()) returns.put(key,(previous.get(key)-values.get(key))/(double)values.get(key));
                samples.addFirst(new Dependence.Sample(at.plusSeconds(60),basis,returns,
                        index.subtract(level).divide(level,java.math.MathContext.DECIMAL128).doubleValue()));
            }
            previous=values;
            index=level;
        }
        return Dependence.calculate(samples,exposure,groups,window,minimum,Duration.ofMinutes(1),basis);
    }

    private static final class Times {
        private Instant until;
        Times(Instant until,Instant technical) {this.until=until; include(technical);}
        void include(Instant other) {if (other.isBefore(until)) until=other;}
    }
    private static BigDecimal level(IndexAnchor value,Instant now,Times times) {
        if (value==null) return null;
        require(now.isBefore(value.expires()),"BENCHMARK_EXPIRED");
        times.include(value.expires());
        return value.points();
    }
    private String anchor(Cut cut,Price price,MarketCalendar.Window segment,Times times) {
        if (price!=null) {
            times.include(price.expires());
            if (!segment.from().equals(price.from())||!segment.to().equals(price.to())) return "DIFFERENT_SEGMENT";
        }
        return policy.status(cut,price);
    }
    private static BigDecimal amount(Price price,String status) {
        return "ELIGIBLE".equals(status)?BigDecimal.valueOf(price.paise(),2):null;
    }
    private static Long skew(List<Lineage> rows,boolean first,IndexAnchor index) {
        var clocks=new ArrayList<Instant>();
        if (index!=null&&index.points()!=null) clocks.add(index.observed());
        for (var row:rows) if ("ELIGIBLE".equals(first?row.startStatus():row.endStatus()))
            clocks.add((first?row.start():row.end()).lastTradeAt());
        return clocks.size()<2?null:Duration.between(Collections.min(clocks),Collections.max(clocks)).toMillis();
    }
    private static boolean grid(Instant at) {return at!=null&&at.getNano()==0&&at.getEpochSecond()%60==0;}
    static void require(boolean ok,String reason) {if (!ok) throw new IllegalArgumentException(reason);}
}
