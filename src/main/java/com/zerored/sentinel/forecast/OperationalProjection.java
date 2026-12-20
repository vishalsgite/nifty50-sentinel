package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.basket.BasketMath;
import com.zerored.sentinel.basket.BasketState;
import com.zerored.sentinel.basket.BasketStore;
import com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.Feature;
import com.zerored.sentinel.intelligence.gmie.ForecastHorizon;
import com.zerored.sentinel.technical.TechnicalController.IndexAnchor;
import com.zerored.sentinel.market.MarketCalendar.Window;
import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;

final class OperationalProjection {
    static final String VERSION="SNT11A-OBSERVED-1";

    record Input(UUID listing,UUID company,UUID issuer,UUID security,String isin,String sector,
                 BigDecimal originalWeight,BigDecimal observedStartWeight,BigDecimal effectiveEndWeight,BigDecimal indexPointExposure,
                 String anchorStatus,com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.Price current,
                 com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.Price previous,
                 BigDecimal observedIntervalSimpleReturn,BigDecimal observedIntervalContribution,
                 Map<String,Feature> technicalReferences,List<Feature> financialReferences,
                 List<JsonNode> financialValues,
                 com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.TargetUse direct,
                 com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.TargetUse sectorIntelligence) {}
    record Vector(String version,String usage,String registeredModelCompatibility,boolean predictorEligible,
                  UUID basket,UUID predecessor,UUID companyRevision,String profile,Instant intervalStart,Instant decisionBoundary,
                  Instant evidenceKnowledge,Instant basketWitness,Instant projectedAt,
                  UUID edition,String referenceHash,String calendarHash,String taxonomy,String taxonomyVersion,
                  String basketDefinition,String volumeWindow,String basketTier,String observedStatus,
                  BigDecimal divisor,Instant segmentStart,Instant segmentEnd,IndexAnchor indexStart,IndexAnchor indexEnd,
                  Map<String,com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.Population> coverage,
                  Map<String,BasketMath.Distribution> sectors,BigDecimal observedIntervalResidual,
                  List<Input> companies,List<PlanEvidence> intelligence,Map<String,String> missingPredictorFamilies) {}
    record PlanEvidence(UUID plan,String binding,UUID request,Instant sourceDecision,Instant durableAt,
                        Instant expires,String status,List<Assessment> assessments) {}
    record Assessment(String family,String subject,String revision,String predecessor,String state) {}
    record Obligation(ForecastHorizon horizon,String subject,Instant target,String authority,String timing) {}

    private OperationalProjection() {}

    static Vector observed(BasketStore.Revision record,Window session,Instant readAt,Map<UUID,JsonNode> finances,List<PlanEvidence> intelligence) {
        BasketState s=record.state();
        require(record.available().isBefore(readAt) && s.cut().knowledge().compareTo(record.available())<=0
                && s.inputs().size()==50 && s.attribution().companies().size()==50);
        var actual=new java.util.HashMap<UUID,BasketMath.Name>();
        for (var n:s.attribution().companies()) require(actual.putIfAbsent(n.input().listing(),n)==null);
        var companies=new ArrayList<Input>();
        var known=new java.util.HashSet<UUID>();
        BigDecimal divisor=s.attribution().tier()==BasketMath.Tier.A?s.weightAuthority().divisor():null;
        for (var position:s.inputs()) {
            var row=actual.get(position.listing());
            require(known.add(position.listing()) && row!=null && position.sector().equals(row.input().sector()));
            BigDecimal exposure=null;
            var basis=row.input();
            if (divisor!=null && "ELIGIBLE".equals(position.endStatus()) && basis.crossing()==BasketMath.Crossing.NONE
                    && basis.end()!=null && basis.shares()!=null && basis.iwf()!=null && basis.factor()!=null) {
                exposure=basis.end().multiply(basis.shares()).multiply(basis.iwf()).multiply(basis.factor())
                        .divide(divisor,MathContext.DECIMAL128);
            }
            require(s.profile()!=BasketState.Mode.MARKET_ONLY ||
                    (position.financial().isEmpty()&&position.direct()==null&&position.sectorUse()==null));
            BigDecimal endWeight=exposure!=null&&"EXACT".equals(s.attribution().status())
                    &&s.attribution().reconstructedEnd()!=null&&s.attribution().reconstructedEnd().signum()>0
                    ?exposure.divide(s.attribution().reconstructedEnd(),MathContext.DECIMAL128):null;
            companies.add(new Input(position.listing(),position.company(),position.issuer(),position.security(),position.isin(),
                    position.sector(),basis.weight(),row.weight(),endWeight,exposure,
                    position.endStatus(),position.end(),position.start(),row.simple(),row.points(),
                    position.technical(),position.financial(),
                    position.financial().stream().map(f -> finances.get(f.revision())).filter(java.util.Objects::nonNull).toList(),
                    position.direct(),position.sectorUse()));
        }
        companies.sort(Comparator.comparing(Input::listing));
        return new Vector(VERSION,"OBSERVED_CONTEXT_ONLY","SNT09B_R_OPERATIONAL_EQUIVALENCE_UNPROVED",false,
                record.id(),record.predecessor(),s.companyRevision(),s.profile().name(),s.start(),s.cut().market(),
                s.cut().knowledge(),record.available(),readAt,s.edition(),s.referenceHash(),s.calendarHash(),s.taxonomy(),
                s.taxonomyVersion(),s.version(),s.volumeWindow(),s.attribution().tier().name(),s.attribution().status(),divisor,
                session==null?null:session.from(),session==null?null:session.to(),s.indexStart(),s.indexEnd(),s.coverage(),
                s.attribution().sectors(),s.attribution().intervalResidual(),List.copyOf(companies),List.copyOf(intelligence),
                Map.of("history","SIX_EXACT_WITNESSED_QUOTES_UNPROVED",
                       "technical","REGISTERED_WINDOW_AND_PUBLICATION_PROOF_UNAVAILABLE",
                       "sector","REGISTERED_LEAVE_ONE_OUT_INPUT_UNPROVED",
                       "index","REGISTERED_LAG_AND_INDEPENDENT_INDEX_GRID_UNPROVED",
                       "weight","REGISTERED_EXPOSURE_EDITION_UNPROVED",
                       "context","ENRICHED_MODELS_UNREGISTERED"));
    }

    static List<Obligation> obligations(Vector cut,List<ForecastHorizon> horizons,Instant recorded) {
        if (!"MARKET_ONLY".equals(cut.profile())) return List.of();
        var rows=new ArrayList<Obligation>();
        for (var h:horizons) {
            var target=h.minutes()==0?cut.segmentEnd():cut.decisionBoundary().plusSeconds(60L*h.minutes());
            String timing;
            if (cut.segmentEnd()==null || target==null) timing="UNQUALIFIED_SEGMENT";
            else if (!target.isAfter(cut.decisionBoundary()) ||
                    target.isAfter(cut.segmentEnd()) || (h.minutes()==0 && target.isBefore(cut.decisionBoundary().plusSeconds(60)))) timing="OUTSIDE_SEGMENT";
            else if (!recorded.isBefore(target)) timing="LATE_FOR_TARGET";
            else if (!cut.basketWitness().isBefore(cut.decisionBoundary())) timing="NOT_KNOWN_BY_DECISION";
            else timing="TIMELY";
            for (var name:cut.companies()) rows.add(new Obligation(h,name.listing().toString(),target,
                    "ELIGIBLE".equals(name.anchorStatus())?"MODEL_COMPATIBILITY_UNPROVED":"SOURCE_MISSING",timing));
            rows.add(new Obligation(h,"NIFTY_50",target,
                    cut.indexEnd()!=null&&cut.indexEnd().points()!=null?"MODEL_COMPATIBILITY_UNPROVED":"SOURCE_MISSING",timing));
        }
        return List.copyOf(rows);
    }
}
