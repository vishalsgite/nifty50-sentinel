package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.reference.ReferenceData.CorporateAction;
import com.zerored.sentinel.reference.ReferenceData.ActionStatus;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialOutput.*;
import static com.zerored.sentinel.intelligence.Measures.Reason.*;

final class ValuationMath {
    private ValuationMath() {}
    static final String RAW_COMMON = "RAW_EFFECTIVE_COMMON";
    record ShareResolution(BigDecimal shares,Reason reason,List<String> actionIds) {}

    static List<String> capital(FinancialOutput out,FinancialPeriods.Frame current,FinancialPeriods.Frame ttm,
                                FinancialPeriods.Frame previous,Fact issued,Price price,Cut cut,Duration maxAge,
                                List<CorporateAction> actions) {
        var priceReason=priceReason(price,cut,maxAge,current.context());
        BigDecimal marketPrice=priceReason==null?price.value():null;
        var share=shares(issued,price,cut,actions);
        var valuationReason=priceReason!=null?priceReason:share.reason();
        var cap=product(marketPrice,share.shares());
        var earnings=ttm.value(Code.ORDINARY_PARENT_EARNINGS);
        var sales=ttm.value(Code.OPERATING_REVENUE);
        var cfo=ttm.value(Code.CFO);
        var fcf=FinancialMath.fcf(ttm);
        var floatFraction=current.value(Code.FREE_FLOAT);
        if(floatFraction!=null&&(floatFraction.signum()<0||floatFraction.compareTo(BigDecimal.ONE)>0))floatFraction=null;

        out.use(true);
        out.number("effective_ordinary_shares","known effective share count with verified split or bonus successors",
                share.shares(),"shares",share.reason()==null?MISSING_INPUT:share.reason());
        var consolidation=current.context().scope()==Scope.CONSOLIDATED;
        out.number("market_cap","qualified raw price times effective compatible ordinary share count",cap,"INR",valuationReason==null?MISSING_INPUT:valuationReason);
        out.number("free_float_market_cap","market cap times qualified free-float factor",
                product(cap,floatFraction),"INR",valuationReason==null?MISSING_INPUT:valuationReason);
        out.use(consolidation);
        multiple(out,"pe","ordinary equity capitalization / positive TTM ordinary-parent earnings",cap,earnings,valuationReason);
        multiple(out,"pb","ordinary equity capitalization / positive point-in-time common equity",cap,current.value(Code.PARENT_COMMON_EQUITY),valuationReason);
        multiple(out,"ps","ordinary equity capitalization / positive TTM operating sales",cap,sales,valuationReason);
        multiple(out,"price_cfo","ordinary equity capitalization / positive TTM operating cash flow",cap,cfo,valuationReason);
        multiple(out,"price_fcf","ordinary equity capitalization / positive TTM free cash flow",cap,fcf,valuationReason);
        var industry=SectorMath.industrial(out.sector)&&consolidation;
        var cash=add(nonnegative(current.value(Code.UNRESTRICTED_CASH)),nonnegative(current.value(Code.LIQUID_NONOPERATING_INVESTMENTS)));
        var claims=add(FinancialMath.debt(current),nonnegative(current.value(Code.PREFERRED_CLAIMS)),
                nonnegative(current.value(Code.NONCONTROLLING_EQUITY)));
        var enterprise=diff(add(cap,claims),cash);
        out.use(industry);
        out.number("enterprise_value","cap plus interest-bearing debt, leases, preferred claims and NCI less unrestricted cash and surplus liquid investments",
                enterprise,"INR",valuationReason==null?MISSING_INPUT:valuationReason);
        multiple(out,"ev_ebitda","positive EV / positive qualified TTM EBITDA",positive(enterprise),FinancialMath.ebitda(ttm),valuationReason);
        multiple(out,"ev_ebit","positive EV / positive qualified TTM EBIT",positive(enterprise),ttm.value(Code.EBIT),valuationReason);
        multiple(out,"ev_sales","positive EV / positive qualified TTM operating sales",positive(enterprise),sales,valuationReason);
        out.use(consolidation);
        outputYield(out,"earnings_yield","signed TTM ordinary-parent earnings / positive market cap",earnings,cap,valuationReason);
        outputYield(out,"operating_cash_flow_yield","signed TTM operating cash flow / positive market cap",cfo,cap,valuationReason);
        outputYield(out,"free_cash_flow_yield","signed TTM free cash flow / positive market cap",fcf,cap,valuationReason);
        var dps=ttm.values().get(Code.ORDINARY_DIVIDEND_PER_SHARE);
        boolean basisMatched=price!=null&&dps!=null&&dps.evidence().stream().allMatch(f->price.shareBasis()!=null
                &&price.shareBasis().equals(f.input().shareBasis()));
        out.number("dividend_yield","nonnegative compatible TTM cash dividends per share / raw market price",
                basisMatched&&!dividendBasisBreak(ttm,price,cut,actions)?divide(nonnegative(dps.number()),marketPrice):null,"fraction",
                priceReason!=null?priceReason:dps==null?MISSING_INPUT:INCOMPATIBLE_BASIS);
        var earningsGrowth=growth(ttm,previous,Code.ORDINARY_PARENT_EARNINGS);
        multiple(out,"peg_ttm_yoy","positive trailing P/E / positive TTM earnings growth expressed in percentage points",
                divide(cap,earnings),product(earningsGrowth,n(100)),valuationReason);
        out.use(true);
        out.number("valuation_percentile","qualified historical valuation percentile at comparable prior knowledge cuts",null,"fraction",UNSUPPORTED);
        out.number("sector_relative_valuation","valuation relative to comparable sector peers",null,"ratio",NO_PEERS);
        return share.actionIds();
    }

    private static boolean dividendBasisBreak(FinancialPeriods.Frame ttm,Price price,Cut cut,List<CorporateAction> available) {
        var historyStart=ttm.from().atStartOfDay(com.zerored.sentinel.history.History.EXCHANGE_ZONE).toInstant();
        return knownActions(price,cut,available).stream().anyMatch(a->a.status()!=ActionStatus.WITHDRAWN
                &&a.effectiveAt()!=null&&!a.effectiveAt().isBefore(historyStart)&&!a.effectiveAt().isAfter(cut.market())
                &&affectsShareBasis(a));
    }

    private static boolean affectsShareBasis(CorporateAction action) {
        return switch(action.kind()) {
            case DIVIDEND,SYMBOL_CHANGE,INDEX_ADDITION,INDEX_REMOVAL,FREE_FLOAT_CHANGE -> false;
            default -> true;
        };
    }

    private static List<CorporateAction> knownActions(Price price,Cut cut,List<CorporateAction> actions) {
        var heads=new TreeMap<UUID,CorporateAction>();
        for(var action:actions) {
            if(price.issuer().equals(action.issuerId())&&(action.securityId()==null||price.security().equals(action.securityId()))
                    &&action.publishedThrough()!=null&&action.publishedThrough().isBefore(cut.knowledge())) {
                heads.merge(action.id(),action,(a,b)->a.revision()>b.revision()?a:b);
            }
        }
        return heads.values().stream().filter(a->a.effectiveAt()!=null)
                .sorted(Comparator.comparing(CorporateAction::effectiveAt).thenComparing(CorporateAction::id)).toList();
    }

    private static void multiple(FinancialOutput out,String key,String formula,BigDecimal numerator,BigDecimal denom,Reason reason) {
        out.number(key,formula,divide(numerator,denom),"ratio",reason==null?badDenominator(denom):reason);
    }

    private static void outputYield(FinancialOutput out,String key,String formula,BigDecimal numerator,BigDecimal denom,Reason reason) {
        out.number(key,formula,divide(numerator,denom),"fraction",reason==null?badDenominator(denom):reason);
    }

    private static Reason priceReason(Price p,Cut cut,Duration max,Context context) {
        if(p==null)return MISSING_INPUT;
        if(p.issuer()==null||!p.issuer().equals(context.issuer())||p.listing()==null||p.security()==null||p.revision()==null
                ||p.knownAt()==null||p.marketAt()==null||p.marketAt().isAfter(cut.market())||!p.knownAt().isBefore(cut.knowledge())
                ||p.knownAt().isBefore(p.marketAt())||positive(p.value())==null||!RAW_COMMON.equals(p.shareBasis()))return UNQUALIFIED_SOURCE;
        return Duration.between(p.marketAt(),cut.market()).compareTo(max)>0?STALE:null;
    }

    static ShareResolution shares(Fact issued,Price price,Cut cut,List<CorporateAction> actions) {
        if(issued==null||issued.normalized()==null||issued.input().effectiveAt()==null||issued.knownAt().isAfter(cut.knowledge())
                ||issued.input().effectiveAt().isAfter(cut.market())||positive(issued.normalized())==null
                ||!RAW_COMMON.equals(issued.input().shareBasis()))return new ShareResolution(null,MISSING_INPUT,List.of());
        if(price==null)return new ShareResolution(null,UNQUALIFIED_SOURCE,List.of());
        BigDecimal shares=issued.normalized();
        var ids=new ArrayList<String>();
        for(var action:knownActions(price,cut,actions)) {
            if(action.status()==ActionStatus.WITHDRAWN||!action.effectiveAt().isAfter(issued.input().effectiveAt())
                    ||action.effectiveAt().isAfter(cut.market()))continue;
            switch(action.kind()) {
                case DIVIDEND,SYMBOL_CHANGE,INDEX_ADDITION,INDEX_REMOVAL,FREE_FLOAT_CHANGE -> {continue;}
                default -> ids.add(action.id()+"/"+action.revision());
            }
            if(action.status()!=ActionStatus.EFFECTIVE||action.terms()==null) return new ShareResolution(null,UNRESOLVED_ACTION,List.copyOf(ids));
            var terms=action.terms();
            var newShares=switch(action.kind()) {
                case SPLIT -> positive(terms.newShares());
                case BONUS -> add(positive(terms.newShares()),positive(terms.oldShares()));
                default -> null;
            };
            shares=divide(product(shares,newShares),terms.oldShares());
            if(shares==null||shares.stripTrailingZeros().scale()>0)return new ShareResolution(null,UNRESOLVED_ACTION,List.copyOf(ids));
        }
        return new ShareResolution(shares,null,List.copyOf(ids));
    }
}
