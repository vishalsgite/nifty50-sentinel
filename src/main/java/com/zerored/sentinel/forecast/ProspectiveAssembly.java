package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.basket.BasketMath;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketCalendar.Window;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQueryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;
import static com.zerored.sentinel.forecast.ProspectiveEvidence.micros;
import static com.zerored.sentinel.forecast.ProspectiveFeatures.quoteAt;

final class ProspectiveAssembly {
    static final class AuthorityUnavailable extends IllegalArgumentException {
        AuthorityUnavailable(String reason) { super(reason); }
    }

    private static void authority(boolean valid,String reason) {
        if (!valid) throw new AuthorityUnavailable(reason);
    }

    record Frozen(ObjectNode body,List<UUID> market,List<UUID> index,UUID edition,Instant expiry) {}
    private record Company(Member member,BigDecimal shares,List<ProspectiveEvidence.Cash> prices,ObjectNode features,
                           ObjectNode proof,String technicalRevision) {}

    private final ObjectMapper json;
    private final ReferenceQueryService refs;
    private final ProspectiveEvidence source;
    private final MarketCalendar calendar;
    private final String calendarHash;
    private final String benchmarkSource;
    private final UUID benchmarkAuthority;
    private final String cashRights;
    private final BigDecimal divisor;
    private final JsonNode rosterProof;
    private final ForecastCatalog model;
    private final String grant;

    ProspectiveAssembly(ObjectMapper json,ReferenceQueryService refs,ProspectiveEvidence source,MarketCalendar calendar,
                        String calendarHash,String benchmarkSource,UUID benchmarkAuthority,String cashRights,
                        ForecastCatalog model,String grant) {
        this.json=json;
        this.refs=refs;
        this.source=source;
        this.calendar=calendar;
        this.calendarHash=calendarHash;
        this.benchmarkSource=benchmarkSource;
        this.benchmarkAuthority=benchmarkAuthority;
        this.cashRights=cashRights;
        this.model=model;
        this.grant=grant;
        var expected=model.proofs().values().iterator().next();
        divisor=expected.path("divisor").decimalValue();
        rosterProof=expected.path("companies");
        require(divisor.signum()>0 && rosterProof.size()==50);
    }

    Frozen assemble(Window session, Instant t, Instant asOf, Instant approvalExpiry) {
        long elapsed=java.time.Duration.between(session.from(),t).toMinutes();
        int n=Math.toIntExact(elapsed);
        var cut=new ReferenceQuery.Cut(ReferenceData.Scope.SYNTHETIC,t,t);
        var ref=refs.universe(cut);
        authority(ref.status()==ReferenceQuery.Status.AVAILABLE
                && ref.qualification()==ReferenceQuery.Qualification.SYNTHETIC_FIXTURE && ref.data().size()==50
                && ref.indexId().equals("NIFTY_50") && !session.from().isBefore(ref.membership().effectiveFrom())
                && calendar.qualifiedFor(cut.scope(),ref.membership().calendar(),session.from(),session.to(),t,asOf),"PROSPECTIVE_REFERENCE_UNAVAILABLE");
        var weight=ref.membership().weights();
        authority(weight.status()==ReferenceQuery.Status.AVAILABLE && weight.reference().divisor()!=null
                && weight.reference().divisor().compareTo(divisor)==0,"REGISTERED_WEIGHT_BASIS_UNAVAILABLE");
        UUID edition=ref.provenance().editionId();
        Instant expiry=earlier(approvalExpiry,ref.provenance().approvalExpiresAt());
        var qualified=new HashMap<UUID,Member>();
        for (var m:ref.data()) require(qualified.put(m.primaryListing().id(),m)==null);
        var rows=source.cash(ref,session,t);
        var observedIndex=source.benchmark(benchmarkSource,benchmarkAuthority,ref.indexId(),calendarHash,quoteAt(session.from(),n-6),t);
        var contextEnd=t.minusSeconds(60);
        var benchmark=new ArrayList<ProspectiveEvidence.Index>();
        var benchmarkPrices=new ArrayList<BigDecimal>();
        for (int j=n-6;j<=n;j++) {
            var p=observedIndex.get(quoteAt(session.from(),j));
            benchmark.add(p);
            benchmarkPrices.add(p==null?null:p.price());
        }
        var index=benchmark.getLast();
        var indexValues=json.createObjectNode();
        ProspectiveFeatures.history(indexValues,benchmarkPrices.subList(1,7),n);
        var leftIndex=benchmark.getFirst();
        var rightIndex=benchmark.get(5);
        BigDecimal a=leftIndex!=null&&leftIndex.known().isBefore(contextEnd)?leftIndex.price():null;
        BigDecimal b=rightIndex!=null&&rightIndex.known().isBefore(contextEnd)?rightIndex.price():null;
        var basket=new ArrayList<BasketMath.Input>();
        var companies=new ArrayList<Company>();
        var indexIds=new ArrayList<UUID>();
        var marketIds=new ArrayList<UUID>();
        for (var point:benchmark) if (point!=null) {
            expiry=earlier(expiry,point.expiry());
            indexIds.add(point.id());
        }
        for (var expected:rosterProof) {
            var member=qualified.get(UUID.fromString(expected.path("listing").asString()));
            var quantity=verifyRoster(member,expected,cut,session.from(),t);
            var prices=new ArrayList<ProspectiveEvidence.Cash>();
            for (int j=0;j<=n;j++) {
                var point=rows.get(new ProspectiveEvidence.Key(member.securityId(),quoteAt(session.from(),j)));
                if (point!=null && (!source.identities(member,point) || !cashRights.equals(point.observation().rightsId()))) point=null;
                prices.add(point);
                if (point!=null) {
                    marketIds.add(point.observation().id());
                    expiry=earlier(expiry,point.observation().retainUntil());
                }
            }
            var x=json.createObjectNode();
            ProspectiveFeatures.history(x,prices.subList(n-5,n+1).stream().map(ProspectiveAssembly::price).toList(),n);
            String technical=ProspectiveFeatures.technical(x,prices.subList(0,n),member,edition,session,contextEnd,calendarHash);
            var p=json.createObjectNode();
            var anchor=prices.getLast();
            attachCash(member,quantity,anchor,t,p);
            ProspectiveFeatures.book(anchor,t,x,p);
            if (indexValues.has("lag1")) {
                x.set("indexLag",indexValues.path("lag1"));
                x.set("indexEw",indexValues.path("ew"));
            }
            var left=prices.get(n-6);
            var right=prices.get(n-1);
            basket.add(new BasketMath.Input(member.primaryListing().id(),member.sectorId(),atMeasurement(left,contextEnd),
                    atMeasurement(right,contextEnd),member.position().sharesOutstanding(),member.position().investibleWeightFactor(),
                    BigDecimal.ONE,null,null,BasketMath.Crossing.NONE,null,null,null));
            companies.add(new Company(member,quantity,prices,x,p,technical));
        }
        var values=BasketMath.evaluate(new BasketMath.Policy(50,5,BigDecimal.ZERO),BasketMath.Tier.A,basket,divisor,a,b);
        var byListing=new HashMap<UUID,BasketMath.Name>();
        values.companies().forEach(row->byListing.put(row.input().listing(),row));
        ProspectiveFeatures.peers(companies.stream().map(Company::member).toList(),companies.stream().map(Company::features).toList(),
                companies.stream().map(c->byListing.get(c.member().primaryListing().id()).simple()).toList());
        var body=json.createObjectNode().put("version",ProspectiveFeatures.VERSION).put("model",model.modelId())
                .put("trainingEdition",ForecastCatalog.field(model.model(),"reference")).put("decision",micros(t))
                .put("session",micros(session.from())).put("sessionEnd",micros(session.to()))
                .put("edition",ref.provenance().sha256()).put("referenceDigest",ref.provenance().sha256())
                .put("calendar",calendarHash).put("authorityEdition",edition.toString()).put("grant",grant)
                .put("expires",expiry.toString()).put("divisor",divisor);
        body.set("featureSchema",model.proofs().values().iterator().next().path("featureSchema"));
        var indexOut=body.putObject("index").put("listing",ref.indexId()).put("source",benchmarkSource)
                .put("authority",benchmarkAuthority.toString());
        indexOut.set("x",indexValues);
        var indexEvidence=indexOut.putArray("evidence");
        for (int i=0;i<7;i++) {
            var point=benchmark.get(i);
            var cell=indexEvidence.addObject().put("expected",micros(quoteAt(session.from(),n-6+i)));
            if (point==null) cell.put("status","MISSING_OR_LATE");
            else {
                cell.put("revision",point.id().toString()).put("price",point.price());
                source.trace(cell,point);
            }
        }
        if (index==null) indexOut.putNull("anchor").putNull("revision").putNull("observation");
        else {
            indexOut.put("anchor",index.price()).put("revision",index.id().toString());
            source.trace(indexOut.putObject("observation"),index);
        }
        var output=body.putArray("rows");
        for (var c:companies) {
            var x=c.features();
            var match=byListing.get(c.member().primaryListing().id());
            if (match.weight()!=null) x.put("weight",match.weight());
            if (match.points()!=null) x.put("points",match.points());
            if (match.vsIndex()!=null) x.put("vsIndex",match.vsIndex());
            var row=output.addObject();
            row.set("x",x);
            row.set("proof",c.proof());
            c.proof().put("featureWindow",micros(contextEnd)).put("observed5m",match.points());
            var trace=row.putArray("priceEvidence");
            for (int j=0;j<=n;j++) {
                var cash=c.prices().get(j);
                var cell=trace.addObject().put("expected",micros(quoteAt(session.from(),j)));
                if (cash==null) cell.put("status","MISSING_OR_LATE");
                else {
                    source.trace(cell,cash);
                    cell.put("price",cash.price()).put("volumeCounter",cash.observation().quote().cumulativeVolume());
                }
            }
            var missing=c.proof().putArray("missing");
            for (var k:ProspectiveFeatures.COLUMNS) if (!x.has(k)) missing.add(k);
            c.proof().put("reason",c.prices().getLast()==null?"NO_ANCHOR":x.has("lag5")?null:"INSUFFICIENT_HISTORY");
            row.put("technicalRevision",c.technicalRevision());
        }
        return new Frozen(body,List.copyOf(marketIds),List.copyOf(indexIds),edition,expiry);
    }

    private BigDecimal verifyRoster(Member m,JsonNode expected,ReferenceQuery.Cut cut,Instant start,Instant t) {
        require(m!=null && m.primaryListing().status()==ReferenceData.ListingStatus.ACTIVE
                && m.issuerId().toString().equals(expected.path("issuer").asString())
                && m.companyId().toString().equals(expected.path("company").asString())
                && m.securityId().toString().equals(expected.path("security").asString())
                && m.isin().equals(expected.path("isin").asString()) && m.sectorId().equals(expected.path("sector").asString()));
        var p=m.position();
        var quantity=p.sharesOutstanding().multiply(p.investibleWeightFactor());
        require(quantity.compareTo(p.adjustedShares())==0 && quantity.compareTo(expected.path("shares").decimalValue())==0
                && p.fraction().compareTo(expected.path("originalWeight").decimalValue())==0);
        var changes=refs.actions(cut,m.securityId());
        authority(changes.status()==ReferenceQuery.Status.AVAILABLE,"CORPORATE_ACTION_AUTHORITY_UNAVAILABLE");
        var heads=new HashMap<UUID,ReferenceData.CorporateAction>();
        for (var action:changes.data()) if (action.publishedThrough().isBefore(t)) {
            heads.merge(action.id(),action,(a,b)->a.revision()>b.revision()?a:b);
        }
        require(heads.values().stream().allMatch(a->a.status()==ReferenceData.ActionStatus.WITHDRAWN
                || a.effectiveAt()!=null && (a.effectiveAt().isBefore(start)||a.effectiveAt().isAfter(t))));
        return quantity;
    }

    private static void attachCash(Member member,BigDecimal shares,ProspectiveEvidence.Cash anchor,Instant t,ObjectNode p) {
        p.put("listing",member.primaryListing().id().toString()).put("issuer",member.issuerId().toString())
                .put("security",member.securityId().toString()).put("company",member.companyId().toString())
                .put("isin",member.isin()).put("sector",member.sectorId()).put("basis","CASH_RAW")
                .put("originalWeight",member.position().fraction()).put("shares",shares);
        if (anchor==null) {
            for (var key:List.of("anchor","revision","source","exchange","received","published","sourceExpiry","durableKnowledge")) p.putNull(key);
        } else {
            var observed=micros(anchor.observed());
            p.put("anchor",anchor.price()).put("revision",anchor.observation().id().toString()).put("source",observed)
                    .put("exchange",observed).put("received",micros(anchor.observation().receivedAt()))
                    .put("published",micros(anchor.known())).put("sourceExpiry",micros(anchor.observation().retainUntil()))
                    .put("durableKnowledge",micros(anchor.known()));
        }
    }

    private static BigDecimal atMeasurement(ProspectiveEvidence.Cash p,Instant contextEnd) {
        return p!=null && p.known().isBefore(contextEnd)?p.price():null;
    }

    private static BigDecimal price(ProspectiveEvidence.Cash p) { return p==null?null:p.price(); }

    static Instant earlier(Instant a,Instant b) { return b!=null && b.isBefore(a)?b:a; }
}
