package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.intelligence.Measures.Result;
import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.reference.ReferenceData.CorporateAction;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialOutput.*;
import static com.zerored.sentinel.financial.FinancialPeriods.Target.*;
import static com.zerored.sentinel.intelligence.Measures.Reason.*;

public final class FinancialMath {
    private FinancialMath() {}
    public record Calculation(Context context,LocalDate from,LocalDate end,Cut cut,String mode,
                              List<UUID> factIds,List<Fact> inputs,List<String> actionEvidence,Price price,List<Result> values) {}
    public record Expectation(Code code,Context context,Period period,BigDecimal normalized,java.time.Instant publishedUpper,
                              java.time.Instant witnessedAt,String evidence) {}
    public record Surprise(BigDecimal difference,Reason reason,String expectation,UUID actual) {}

    public static Calculation calculate(FinancialPeriods periods,LocalDate end,FinancialPeriods.Target target,Cut cut,
                                        Price price,Duration maximumAge,List<CorporateAction> actions) {
        return prepare(periods,end,target,cut).evaluate(price,maximumAge,actions);
    }

    public static Prepared prepare(FinancialPeriods periods,LocalDate end,FinancialPeriods.Target target,Cut cut) {
        var qualified=periods.asOf(cut);
        return new Prepared(fundamentals(qualified,end,target),qualified.latestShareCount(cut.market()),cut);
    }

    static Fundamentals fundamentals(FinancialPeriods qualified,LocalDate end,FinancialPeriods.Target target) {
        var current=qualified.select(end,target);
        var q=qualified.select(end,QUARTER);
        var priorQ=qualified.select(end.minusMonths(3),QUARTER);
        var twoPrior=qualified.select(end.minusMonths(6),QUARTER);
        var priorY=qualified.select(end.minusYears(1),QUARTER);
        var ttm=qualified.select(end,TTM);
        var oldTtm=qualified.select(end.minusYears(1),TTM);
        var out=new FinancialOutput(current.context().sector());
        for(Code c:Code.values())out.report(c,current.value(c));
        profit(out,current,q,priorQ,twoPrior,priorY,ttm,oldTtm);
        balance(out,current,ttm,oldTtm,target);
        SectorMath.derive(out,current,priorY);
        var all=new ArrayList<>(java.util.stream.Stream.of(current,q,priorQ,twoPrior,priorY,ttm,oldTtm)
                .flatMap(frame->frame.proof().stream()).distinct().sorted(java.util.Comparator.comparing(Fact::id)).toList());
        return new Fundamentals(current,ttm,oldTtm,List.copyOf(all),out.result());
    }

    record Fundamentals(FinancialPeriods.Frame current,FinancialPeriods.Frame ttm,FinancialPeriods.Frame prior,
                        List<Fact> facts,List<Result> values) {
        Fact ordinaryEarnings() {
            var term=current.values().get(Code.ORDINARY_PARENT_EARNINGS);
            return term!=null&&term.evidence().size()==1?term.evidence().getFirst():null;
        }

        Calculation reprice(Fact shares,Cut cut,Price price,Duration maxAge,List<CorporateAction> actions) {
            var valuations=new FinancialOutput(current.context().sector());
            disclosures(valuations,current,cut);
            var actionEvidence=ValuationMath.capital(valuations,current,ttm,prior,shares,price,cut,maxAge,actions);
            var output=new ArrayList<>(values);
            output.addAll(valuations.result());
            var proof=new ArrayList<>(facts);
            if (shares!=null&&proof.stream().noneMatch(f -> f.id().equals(shares.id()))) proof.add(shares);
            return new Calculation(current.context(),current.from(),current.end(),cut,cut.mode(),
                    proof.stream().map(Fact::id).toList(),List.copyOf(proof),actionEvidence,price,List.copyOf(output));
        }
    }

    public static final class Prepared {
        private final Fundamentals fundamentals;
        private final Fact shares;
        private final Cut cut;

        private Prepared(Fundamentals fundamentals,Fact shares,Cut cut) {
            this.fundamentals=fundamentals;this.shares=shares;this.cut=cut;
        }

        public Calculation evaluate(Price price,Duration maxAge,List<CorporateAction> actions) {
            return fundamentals.reprice(shares,cut,price,maxAge,actions);
        }
    }

    private static void profit(FinancialOutput out,FinancialPeriods.Frame c,FinancialPeriods.Frame q,
                               FinancialPeriods.Frame previous,FinancialPeriods.Frame two,FinancialPeriods.Frame lastYear,
                               FinancialPeriods.Frame ttm,FinancialPeriods.Frame oldTtm) {
        var sales=c.value(Code.OPERATING_REVENUE);
        var earnings=c.value(Code.ORDINARY_PARENT_EARNINGS);
        var gross=first(c.value(Code.GROSS_PROFIT),diff(sales,c.value(Code.COST_OF_SALES)));
        var calculated=add(c.value(Code.EBIT),c.value(Code.DEPRECIATION_AMORTIZATION));
        boolean industry=SectorMath.industrial(out.sector);
        out.use(industry);
        out.money("gross_profit_qualified","reported gross profit or compatible revenue minus cost of sales",gross);
        out.money("ebitda_from_ebit","operating EBIT plus matched D&A",calculated);
        out.money("ebitda_qualified","reported EBITDA or operating EBIT plus matched D&A",first(c.value(Code.EBITDA),calculated));
        out.ratio("gross_margin","gross profit / operating sales",gross,sales);
        out.ratio("operating_margin","operating profit / operating sales",c.value(Code.OPERATING_PROFIT),sales);
        out.ratio("ebit_margin","operating EBIT / operating sales",c.value(Code.EBIT),sales);
        out.ratio("ebitda_margin","qualified EBITDA / operating sales",ebitda(c),sales);
        out.ratio("net_margin","net income / operating sales",c.value(Code.NET_PROFIT),sales);
        out.use(true).ratio("effective_tax_rate","tax expense / positive pre-tax profit",c.value(Code.TAX_EXPENSE),c.value(Code.PROFIT_BEFORE_TAX));
        out.perShare("basic_eps","ordinary parent earnings / basis-matched basic weighted shares",
                earnings,matchingShares(c,Code.ORDINARY_PARENT_EARNINGS,Code.BASIC_WEIGHTED_SHARES));
        out.perShare("diluted_eps","diluted ordinary earnings / basis-matched diluted weighted shares",
                c.value(Code.DILUTED_ORDINARY_EARNINGS),matchingShares(c,Code.DILUTED_ORDINARY_EARNINGS,Code.DILUTED_WEIGHTED_SHARES));
        for(Code code:List.of(Code.OPERATING_REVENUE,Code.NET_PROFIT,Code.OPERATING_PROFIT,Code.EBITDA,Code.REPORTED_BASIC_EPS,Code.CFO)) {
            out.use(SectorMath.applicable(code,out.sector));
            String k=key(code);
            out.growth(k+"_qoq",q,previous,code);
            out.growth(k+"_yoy",q,lastYear,code);
            out.number(k+"_qoq_amount","signed comparable quarter amount change",
                    compatible(q,previous,code)?diff(q.value(code),previous.value(code)):null,unit(code.dimension()));
            out.number(k+"_acceleration","current QoQ growth minus preceding QoQ growth",
                    diff(growth(q,previous,code),growth(previous,two,code)),"fraction");
        }
        for(Code code:List.of(Code.OPERATING_REVENUE,Code.NET_PROFIT)) {
            out.use(SectorMath.applicable(code,out.sector)).growth(key(code)+"_ttm_yoy",ttm,oldTtm,code);
        }
        for(Code code:List.of(Code.GROSS_PROFIT,Code.OPERATING_PROFIT,Code.NET_PROFIT)) {
            boolean joined=compatible(q,lastYear,code)&&compatible(q,lastYear,Code.OPERATING_REVENUE);
            out.use(industry).number(key(code)+"_margin_change_pp","100 times current minus comparable prior-year margin",
                    joined?product(diff(divide(q.value(code),q.value(Code.OPERATING_REVENUE)),
                        divide(lastYear.value(code),lastYear.value(Code.OPERATING_REVENUE))),n(100)):null,"percentage-points");
        }
    }

    private static void balance(FinancialOutput out,FinancialPeriods.Frame c,FinancialPeriods.Frame t,FinancialPeriods.Frame prior,
                                FinancialPeriods.Target target) {
        var industry=SectorMath.industrial(out.sector);
        var cash=c.value(Code.UNRESTRICTED_CASH);
        var liquid=c.value(Code.LIQUID_NONOPERATING_INVESTMENTS);
        var debt=debt(c);
        var net=diff(debt,add(cash,liquid));
        var working=diff(add(c.value(Code.INVENTORY),c.value(Code.RECEIVABLES)),c.value(Code.PAYABLES));
        var sales=t.value(Code.OPERATING_REVENUE);
        var avgAssets=average(t,prior,Code.ASSETS);
        out.use(industry);
        out.money("interest_bearing_debt","short and long debt plus separately reported leases",debt);
        out.money("net_debt","interest-bearing debt less unrestricted cash and eligible liquid investments",net);
        out.money("working_capital","current assets minus current liabilities",diff(c.value(Code.CURRENT_ASSETS),c.value(Code.CURRENT_LIABILITIES)));
        out.money("operating_working_capital","inventory plus receivables minus payables",working);
        out.money("capital_employed","assets minus current liabilities",capital(c));
        out.ratio("debt_equity","interest-bearing debt / positive common equity",debt,c.value(Code.PARENT_COMMON_EQUITY));
        out.ratio("debt_assets","interest-bearing debt / positive assets",debt,c.value(Code.ASSETS));
        out.ratio("net_debt_ebitda","net debt / positive TTM EBITDA",net,ebitda(t));
        out.ratio("interest_cover","TTM operating EBIT / matching gross interest expense",t.value(Code.EBIT),t.value(Code.INTEREST_EXPENSE));
        out.ratio("current_ratio","current assets / current liabilities",c.value(Code.CURRENT_ASSETS),c.value(Code.CURRENT_LIABILITIES));
        out.ratio("quick_ratio","unrestricted cash, eligible liquid investments and receivables / current liabilities",
                add(cash,liquid,c.value(Code.RECEIVABLES)),c.value(Code.CURRENT_LIABILITIES));
        out.ratio("working_capital_efficiency","TTM sales / positive operating net working capital",sales,working);
        out.ratio("asset_turnover","TTM operating sales / mean opening and closing positive assets",sales,avgAssets);
        out.ratio("roce","TTM EBIT / mean opening and closing positive capital employed",t.value(Code.EBIT),
                positiveAverage(capital(t),capital(prior)));
        var tax=c.value(Code.OPERATING_TAX_RATE);
        var nopat=target==YEAR&&tax!=null&&tax.signum()>=0&&tax.compareTo(BigDecimal.ONE)<=0
                ?product(t.value(Code.EBIT),BigDecimal.ONE.subtract(tax)):null;
        out.money("nopat","annual operating EBIT times one minus matched normalized operating tax rate",nopat);
        out.ratio("roic","annual NOPAT / mean matched positive invested capital",nopat,average(t,prior,Code.INVESTED_CAPITAL));
        var inventory=average(t,prior,Code.INVENTORY);
        var dio=days(inventory,t.value(Code.COST_OF_SALES),t.days());
        var dso=days(average(t,prior,Code.RECEIVABLES),sales,t.days());
        var dpo=days(average(t,prior,Code.PAYABLES),t.value(Code.PURCHASES),t.days());
        out.ratio("inventory_turnover","TTM cost of sales / mean positive inventory",t.value(Code.COST_OF_SALES),inventory);
        out.number("inventory_days","TTM days times average inventory / cost of sales",dio,"days");
        out.number("receivable_days","TTM days times average receivables / operating sales",dso,"days");
        out.number("payable_days","TTM days times average payables / qualified purchases",dpo,"days");
        out.number("cash_conversion_cycle","inventory days plus receivable days less payable days",diff(add(dio,dso),dpo),"days");
        out.money("free_cash_flow","CFO less positive gross PPE and intangible capex",fcf(c));
        out.ratio("cfo_margin","operating cash flow / operating sales",c.value(Code.CFO),c.value(Code.OPERATING_REVENUE));
        out.ratio("fcf_margin","free cash flow proxy / operating sales",fcf(c),c.value(Code.OPERATING_REVENUE));
        out.ratio("cash_conversion","TTM operating cash flow / positive TTM net profit",t.value(Code.CFO),t.value(Code.NET_PROFIT));
        out.ratio("accrual_proxy","TTM profit less operating cash flow / average assets",diff(t.value(Code.NET_PROFIT),t.value(Code.CFO)),avgAssets);
        out.ratio("capex_intensity","gross capex / operating sales",nonnegative(c.value(Code.GROSS_CAPEX)),c.value(Code.OPERATING_REVENUE));
        out.perShare("revenue_per_share","operating sales / weighted-average shares",c.value(Code.OPERATING_REVENUE),c.value(Code.BASIC_WEIGHTED_SHARES));
        out.perShare("cfo_per_share","CFO / weighted-average shares",c.value(Code.CFO),c.value(Code.BASIC_WEIGHTED_SHARES));
        out.perShare("fcf_per_share","free cash flow proxy / weighted-average shares",fcf(c),c.value(Code.BASIC_WEIGHTED_SHARES));
        out.use(true);
        out.ratio("roa","TTM net income / mean opening and closing positive assets",t.value(Code.NET_PROFIT),avgAssets);
        out.ratio("roe","TTM ordinary-parent earnings / mean opening and closing positive common equity",
                t.value(Code.ORDINARY_PARENT_EARNINGS),average(t,prior,Code.PARENT_COMMON_EQUITY));
        out.ratio("dividend_payout","ordinary cash dividends / positive ordinary earnings",
                nonnegative(c.value(Code.COMMON_DIVIDENDS)),c.value(Code.ORDINARY_PARENT_EARNINGS));
        out.ratio("dividend_coverage","positive ordinary earnings / positive ordinary cash dividends",
                positive(c.value(Code.ORDINARY_PARENT_EARNINGS)),c.value(Code.COMMON_DIVIDENDS));
        out.perShare("book_value_per_share","common equity / period-end ordinary shares",
                c.value(Code.PARENT_COMMON_EQUITY),c.value(Code.OUTSTANDING_SHARES));
    }

    private static void disclosures(FinancialOutput out,FinancialPeriods.Frame period,Cut cut) {
        var proof=period.proof();
        var latest=proof.stream().map(Fact::publicationUpper).filter(java.util.Objects::nonNull)
                .filter(t->t.isBefore(cut.market())).max(java.time.Instant::compareTo).orElse(null);
        out.use(true);
        out.number("seconds_since_qualified_disclosure","elapsed seconds since latest selected pre-cut filing release",
                latest==null?null:BigDecimal.valueOf(Duration.between(latest,cut.market()).toMillis(),3),"seconds");
        out.number("selected_revised_fact_count","count of selected fact revisions with a linked predecessor",
                proof.isEmpty()?null:n(proof.stream().filter(f->f.predecessor()!=null).count()),"facts");
        out.number("earnings_surprise","released result less matching evidenced pre-release expectation",
                null,"INR",NO_HISTORICAL_EXPECTATION);
    }

    public static Surprise surprise(Fact actual,Context context,Period period,Expectation previous) {
        if(actual==null||actual.normalized()==null||actual.publicationUpper()==null||previous==null
                ||previous.code()!=actual.input().code()||!context.equals(previous.context())||!period.equals(previous.period())
                ||previous.normalized()==null||previous.publishedUpper()==null||previous.witnessedAt()==null||!label(previous.evidence())
                ||previous.witnessedAt().isBefore(previous.publishedUpper())
                ||!previous.witnessedAt().isBefore(actual.publicationUpper())||!previous.publishedUpper().isBefore(actual.publicationUpper())) {
            return new Surprise(null,NO_HISTORICAL_EXPECTATION,null,actual==null?null:actual.id());
        }
        return new Surprise(actual.normalized().subtract(previous.normalized()),null,previous.evidence(),actual.id());
    }

    public record QualifiedExpectation(Expectation estimate,String metricDefinition,java.time.Instant retainUntil) {}

    public record InitialRelease(java.time.Instant upperBound,String evidence) {}

    public static Surprise qualifiedSurprise(Fact actual,Context context,Period period,InitialRelease initial,
                                             QualifiedExpectation expected,Cut cut) {
        UUID actualId=actual==null?null:actual.id();
        if (actual==null||actual.normalized()==null||actual.publicationUpper()==null||actual.knownAt()==null
                ||actual.retainUntil()==null||!actual.knownAt().isBefore(cut.knowledge())
                ||!actual.retainUntil().isAfter(cut.knowledge())||!actual.publicationUpper().isBefore(cut.knowledge())) {
            return new Surprise(null,UNQUALIFIED_SOURCE,null,actualId);
        }
        if (initial==null||initial.upperBound()==null||!label(initial.evidence())
                ||initial.upperBound().isAfter(actual.publicationUpper())||!initial.upperBound().isBefore(cut.market())
                ||expected==null||expected.estimate()==null||expected.retainUntil()==null
                ||!expected.retainUntil().isAfter(cut.knowledge())) {
            return new Surprise(null,NO_HISTORICAL_EXPECTATION,null,actualId);
        }
        var estimate=expected.estimate();
        if (!actual.input().definition().equals(expected.metricDefinition())
                ||estimate.witnessedAt()==null||estimate.publishedUpper()==null
                ||!estimate.witnessedAt().isBefore(initial.upperBound())||!estimate.publishedUpper().isBefore(initial.upperBound())) {
            return new Surprise(null,NO_HISTORICAL_EXPECTATION,null,actualId);
        }
        return surprise(actual,context,period,estimate);
    }

    private static BigDecimal matchingShares(FinancialPeriods.Frame frame,Code earnings,Code shares) {
        var e=frame.values().get(earnings);var s=frame.values().get(shares);
        if(e==null||s==null)return null;
        var basis=s.evidence().getFirst().input().shareBasis();
        return basis!=null&&e.evidence().stream().allMatch(f->basis.equals(f.input().shareBasis()))?s.number():null;
    }

    static BigDecimal average(FinancialPeriods.Frame a,FinancialPeriods.Frame b,Code code) {
        return compatible(a,b,code)?positiveAverage(a.value(code),b.value(code)):null;
    }
    static BigDecimal debt(FinancialPeriods.Frame f) {
        return add(nonnegative(f.value(Code.SHORT_DEBT)),nonnegative(f.value(Code.LONG_DEBT)),nonnegative(f.value(Code.LEASE_DEBT)));
    }
    static BigDecimal ebitda(FinancialPeriods.Frame f){return first(f.value(Code.EBITDA),add(f.value(Code.EBIT),f.value(Code.DEPRECIATION_AMORTIZATION)));}
    static BigDecimal fcf(FinancialPeriods.Frame f){return diff(f.value(Code.CFO),nonnegative(f.value(Code.GROSS_CAPEX)));}
    private static BigDecimal capital(FinancialPeriods.Frame f){return diff(f.value(Code.ASSETS),f.value(Code.CURRENT_LIABILITIES));}
    private static BigDecimal positiveAverage(BigDecimal a,BigDecimal b){return divide(add(positive(a),positive(b)),BigDecimal.TWO);}
    private static BigDecimal days(BigDecimal value,BigDecimal denominator,long period){return period>0?product(divide(value,denominator),n(period)):null;}
}
