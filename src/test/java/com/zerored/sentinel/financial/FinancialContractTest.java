package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.intelligence.Measures;
import com.zerored.sentinel.reference.ReferenceData.*;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialFacts.Sector.*;
import static com.zerored.sentinel.financial.FinancialFixture.*;
import static org.assertj.core.api.Assertions.*;

class FinancialContractTest {
    @Test void cumulativeFlowsAreSubtractedButStocksAndEpsAreNot() {
        var c=context(2,INDUSTRIAL);
        var fy=LocalDate.of(2023,4,1);
        var earlier=period(c,fy,1,PeriodKind.YTD,1,input(Code.OPERATING_REVENUE,100),input(Code.ASSETS,200));
        var later=period(c,fy,2,PeriodKind.HALF,2,input(Code.OPERATING_REVENUE,260),input(Code.ASSETS,280),input(Code.REPORTED_BASIC_EPS,16));
        var p=new FinancialPeriods(List.of(later,earlier),c);
        var q=p.select(fy.plusMonths(6),FinancialPeriods.Target.QUARTER);
        assertThat(q.value(Code.OPERATING_REVENUE)).isEqualByComparingTo("160");
        assertThat(q.value(Code.ASSETS)).isEqualByComparingTo("280");
        assertThat(q.value(Code.REPORTED_BASIC_EPS)).isNull();
        assertThat(p.select(fy.plusMonths(6),FinancialPeriods.Target.TTM).value(Code.OPERATING_REVENUE)).isNull();
        assertThatThrownBy(()->new FinancialPeriods(List.of(later),context(3,BANK))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void unitNormalizationAndAccountingToleranceUseReportedPrecision() {
        var c=context(3,INDUSTRIAL);
        var crore=new Input(Code.ASSETS,new BigDecimal("2.03"),Unit.CRORE_INR,2,"balance",null,null,null,null,false);
        var lakh=new Input(Code.LIABILITIES,new BigDecimal("102.9"),Unit.LAKH_INR,1,"balance",null,null,null,null,false);
        var equity=new Input(Code.EQUITY,new BigDecimal("1.00"),Unit.CRORE_INR,2,"balance",null,null,null,null,false);
        assertThat(crore.normalized(c)).isEqualByComparingTo("20300000");
        assertThat(lakh.normalized(c)).isEqualByComparingTo("10290000");
        FinancialStore.reconcile(c,Map.of("ASSETS/",crore,"LIABILITIES/",lakh,"EQUITY/",equity));
        var liability=input(Code.LIABILITIES,100);
        assertThatThrownBy(()->FinancialStore.reconcile(c,Map.of("ASSETS/",crore,"LIABILITIES/",liability,"EQUITY/",equity)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Unit.BASIS_POINTS.normalize(BigDecimal.valueOf(125))).isEqualByComparingTo("0.0125");
    }

    @Test void rejectsLossBasedMultiplesAndKeepsSignedYieldAndDifferentShareDefinitions() {
        var c=context(5,INDUSTRIAL);
        var series=new FinancialPeriods(corpus(c,5),c);
        var result=FinancialMath.calculate(series,END,FinancialPeriods.Target.QUARTER,new Cut(CUT,CUT),price(c,80),Duration.ofSeconds(10),List.of());
        assertThat(metric(result,"pe").reason()).isEqualTo(Measures.Reason.INVALID_DENOMINATOR);
        assertThat(metric(result,"earnings_yield").value()).isNegative();
        assertThat(metric(result,"basic_eps").value()).isEqualByComparingTo("-0.6476190476190476190476190476190476");
        assertThat(metric(result,"market_cap").value()).isEqualByComparingTo("10000");
        assertThat(metric(result,"free_float_market_cap").value()).isEqualByComparingTo("4500");
        assertThat(metric(result,"enterprise_value").value()).isEqualByComparingTo("12370");
        assertThat(metric(result,"dividend_yield").value()).isEqualByComparingTo("0.1");
        var bank=context(1,BANK);
        var bankResult=FinancialMath.calculate(new FinancialPeriods(corpus(bank,1),bank),END,FinancialPeriods.Target.QUARTER,
                new Cut(CUT,CUT),price(bank,80),Duration.ofSeconds(10),List.of());
        assertThat(metric(bankResult,"enterprise_value").reason()).isEqualTo(Measures.Reason.NOT_APPLICABLE);
        assertThat(metric(bankResult,"casa_ratio").value()).isEqualByComparingTo("0.3");
    }

    @Test void preparedValuationRequiresPriceWitnessStrictlyBeforeKnowledgeCut() {
        var issuer = context(4, INDUSTRIAL);
        var original = price(issuer, 80);
        var boundaryPrice = new Price(original.listing(), original.security(), original.issuer(), original.value(),
                original.marketAt(), CUT, original.shareBasis(), original.revision());
        var periods = new FinancialPeriods(corpus(issuer, 4), issuer);
        var exact = FinancialMath.prepare(periods, END, FinancialPeriods.Target.QUARTER, new Cut(CUT, CUT));
        var later = FinancialMath.prepare(periods, END, FinancialPeriods.Target.QUARTER, new Cut(CUT, CUT.plusNanos(1000)));

        var withheld = metric(exact.evaluate(boundaryPrice, Duration.ofSeconds(10), List.of()), "market_cap");
        assertThat(withheld.value()).isNull();
        assertThat(withheld.reason()).isEqualTo(Measures.Reason.UNQUALIFIED_SOURCE);
        assertThat(metric(later.evaluate(boundaryPrice, Duration.ofSeconds(10), List.of()), "market_cap").value())
                .isEqualByComparingTo("9600");
    }

    @Test void directPreparedValuationRespectsTheSourceTimeUpperBound() {
        var issuer=context(4,INDUSTRIAL);
        var quote=price(issuer,80);
        var uncertain=new Price(quote.listing(),quote.security(),quote.issuer(),quote.value(),quote.marketAt(),
                quote.knownAt(),quote.shareBasis(),quote.revision(),CUT.plusNanos(1000));
        var prepared=FinancialMath.prepare(new FinancialPeriods(corpus(issuer,4),issuer),END,
                FinancialPeriods.Target.QUARTER,new Cut(CUT,CUT));
        assertThat(metric(prepared.evaluate(uncertain,Duration.ofSeconds(10),List.of()),"market_cap").reason())
                .isEqualTo(Measures.Reason.UNQUALIFIED_SOURCE);
    }

    @Test void aPriceBeforeAnEffectiveSplitCannotValuePostSplitShares() {
        var issuer = context(4, INDUSTRIAL);
        var quote = price(issuer, 80);
        var split = action(issuer, quote, ActionKind.SPLIT, 15, CUT.minusSeconds(1),
                CUT.minusSeconds(1), 2, 1);
        var prepared = FinancialMath.prepare(new FinancialPeriods(corpus(issuer, 4), issuer), END,
                FinancialPeriods.Target.QUARTER, new Cut(CUT, CUT));
        var staleBasis = prepared.evaluate(quote, Duration.ofSeconds(10), List.of(split));
        for (var key : List.of("market_cap", "free_float_market_cap", "pe", "pb", "earnings_yield", "dividend_yield", "enterprise_value")) {
            assertThat(metric(staleBasis, key).value()).as(key).isNull();
            assertThat(metric(staleBasis, key).reason()).as(key).isEqualTo(Measures.Reason.INCOMPATIBLE_BASIS);
        }
    }

    @Test void reusablePreparationExcludesFinancialFactsAtTheExclusiveWitnessBoundary() {
        var issuer = context(4, INDUSTRIAL);
        var statements = new java.util.ArrayList<>(corpus(issuer, 4));
        var latest = statements.removeLast();
        var facts = new java.util.EnumMap<Code, Fact>(latest.facts());
        var sales = facts.get(Code.OPERATING_REVENUE);
        facts.put(Code.OPERATING_REVENUE, new Fact(sales.id(), sales.predecessor(), sales.filingId(), sales.input(),
                sales.normalized(), sales.publicationUpper(), sales.receivedAt(), CUT, sales.document(), sales.retainUntil()));
        statements.add(new Statement(issuer, latest.period(), facts, latest.segments()));
        var result = FinancialMath.calculate(new FinancialPeriods(statements, issuer), END,
                FinancialPeriods.Target.QUARTER, new Cut(CUT, CUT), price(issuer, 80), Duration.ofSeconds(10), List.of());
        assertThat(metric(result, "reported_operating_revenue").value()).isNull();
        assertThat(result.factIds()).doesNotContain(sales.id());
    }

    @Test void sharesRespectKnownCorporateActionsAndWithholdComplexSuccessions() {
        var c=context(4,INDUSTRIAL);
        var p=price(c,80);
        var raw=fact(input(Code.OUTSTANDING_SHARES,100),c,1);
        var split=action(c,p,ActionKind.SPLIT,11,RELEASE.plusSeconds(150),RELEASE.plusSeconds(200),2,1);
        var bonus=action(c,p,ActionKind.BONUS,12,RELEASE.plusSeconds(350),RELEASE.plusSeconds(400),1,2);
        var late=action(c,p,ActionKind.BUYBACK,13,CUT.plusSeconds(10),CUT.minusSeconds(10),1,1);
        var start=new Cut(CUT,CUT);
        assertThat(ValuationMath.shares(raw,p,start,List.of(bonus,split,late)).shares()).isEqualByComparingTo("300");
        assertThat(ValuationMath.shares(raw,p,new Cut(CUT,CUT.plusSeconds(11)),List.of(bonus,split,late)).reason())
                .isEqualTo(Measures.Reason.UNRESOLVED_ACTION);
    }

    @Test void contemporaneousActionsPermitPostSplitPriceAndOnlyApplyEffectiveFreeFloat() {
        var issuer=context(4,INDUSTRIAL);
        var price=price(issuer,80);
        var cut=new Cut(CUT,CUT);
        var split=action(issuer,price,ActionKind.SPLIT,20,CUT.minusSeconds(3),CUT.minusSeconds(3),2,1);
        var floatTerms=new ActionTerms(null,null,null,null,null,null,null,null,null,new BigDecimal("0.33"));
        var floatChange=new CorporateAction(new UUID(32,21),1,null,ActionKind.FREE_FLOAT_CHANGE,ActionStatus.EFFECTIVE,
                issuer.issuer(),price.security(),CUT.minusSeconds(4),CUT.minusSeconds(4),CUT.minusSeconds(4),
                END,END,"fixture-float",floatTerms);
        var prepared=FinancialMath.prepare(new FinancialPeriods(corpus(issuer,4),issuer),END,FinancialPeriods.Target.QUARTER,cut);
        var result=prepared.evaluate(price,Duration.ofSeconds(10),List.of(split,floatChange));
        assertThat(metric(result,"market_cap").value()).isEqualByComparingTo("19200");
        assertThat(metric(result,"free_float_market_cap").value()).isEqualByComparingTo("6336");
        assertThat(result.actionEvidence()).contains(floatChange.id()+"/1");
        assertThat(metric(result,"dividend_yield").reason()).isEqualTo(Measures.Reason.INCOMPATIBLE_BASIS);
    }

    @Test void aDateOnlyShareActionWithholdsUntilItsContemporaneousBasisIsKnown() {
        var issuer=context(4,INDUSTRIAL);
        var price=price(issuer,80);
        var issued=fact(input(Code.OUTSTANDING_SHARES,100),issuer,1);
        var day=LocalDate.ofInstant(CUT,com.zerored.sentinel.history.History.EXCHANGE_ZONE);
        var announced=new CorporateAction(new UUID(32,22),1,null,ActionKind.SPLIT,ActionStatus.CONFIRMED,
                issuer.issuer(),price.security(),RELEASE,RELEASE,null,day,day,"fixture-date-only",null);
        assertThat(ValuationMath.shares(issued,price,new Cut(CUT,CUT),List.of(announced)).reason())
                .isEqualTo(Measures.Reason.UNRESOLVED_ACTION);
    }

    @Test void dividendBasisSpanningPriorSplitWithholdsEvenWithNewShareCount() {
        var c=context(4,INDUSTRIAL);
        var price=price(c,80);
        var cut=new Cut(CUT,CUT);
        var priorSplit=action(c,price,ActionKind.SPLIT,14,RELEASE.minusSeconds(90_000),RELEASE.minusSeconds(60_000),2,1);
        var series=new FinancialPeriods(corpus(c,4),c);
        var prepared=FinancialMath.prepare(series,END,FinancialPeriods.Target.QUARTER,cut);
        var qualified=prepared.evaluate(price,Duration.ofSeconds(10),List.of(priorSplit));
        assertThat(metric(qualified,"market_cap").value()).isEqualByComparingTo("9600");
        assertThat(metric(qualified,"dividend_yield").reason()).isEqualTo(Measures.Reason.INCOMPATIBLE_BASIS);
        assertThat(qualified).isEqualTo(FinancialMath.calculate(series,END,FinancialPeriods.Target.QUARTER,cut,price,
                Duration.ofSeconds(10),List.of(priorSplit)));
    }

    @Test void expectationMustBeWitnessedBeforeTheRelease() {
        var c=context(5,INDUSTRIAL);
        var q=corpus(c,5).getLast();
        var actual=q.fact(Code.NET_PROFIT);
        var before=new FinancialMath.Expectation(Code.NET_PROFIT,c,q.period(),BigDecimal.valueOf(-70),RELEASE.minusSeconds(10),
                RELEASE.minusSeconds(1),"fixture-prior");
        assertThat(FinancialMath.surprise(actual,c,q.period(),before).difference()).isEqualByComparingTo("2");
        var onRelease=new FinancialMath.Expectation(Code.NET_PROFIT,c,q.period(),BigDecimal.valueOf(-70),RELEASE.minusSeconds(1),
                RELEASE,"fixture-late");
        assertThat(FinancialMath.surprise(actual,c,q.period(),onRelease).reason()).isEqualTo(Measures.Reason.NO_HISTORICAL_EXPECTATION);
        var unqualified=new FinancialSettings(false,null,null,null,null,null,null,0,null);
        assertThat(unqualified.enabled()).isFalse();
        var revised=new Fact(actual.id(),UUID.randomUUID(),actual.filingId(),actual.input(),new BigDecimal("53"),
                actual.publicationUpper().plusSeconds(60),actual.receivedAt().plusSeconds(60),
                actual.knownAt().plusSeconds(60),actual.document(),actual.retainUntil());
        var cut=new Cut(actual.publicationUpper().plusSeconds(5),revised.knownAt().plusSeconds(1));
        var initial=new FinancialMath.InitialRelease(actual.publicationUpper(),"first-release");
        var expectation=new FinancialMath.QualifiedExpectation(before,actual.input().definition(),cut.knowledge().plusSeconds(1));
        assertThat(FinancialMath.qualifiedSurprise(revised,c,q.period(),initial,expectation,cut).difference())
                .isEqualByComparingTo(new BigDecimal("53").subtract(before.normalized()));
        assertThat(FinancialMath.qualifiedSurprise(revised,c,q.period(),initial,
                new FinancialMath.QualifiedExpectation(onRelease,actual.input().definition(),cut.knowledge().plusSeconds(1)),cut).reason())
                .isEqualTo(Measures.Reason.NO_HISTORICAL_EXPECTATION);
        assertThat(FinancialMath.qualifiedSurprise(revised,c,q.period(),initial,
                new FinancialMath.QualifiedExpectation(before,"incompatible-source-unit",cut.knowledge().plusSeconds(1)),cut).reason())
                .isEqualTo(Measures.Reason.NO_HISTORICAL_EXPECTATION);
        assertThat(FinancialMath.qualifiedSurprise(revised,c,q.period(),initial,
                new FinancialMath.QualifiedExpectation(before,actual.input().definition(),cut.knowledge()),cut).reason())
                .isEqualTo(Measures.Reason.NO_HISTORICAL_EXPECTATION);
    }

    static Measures.Result metric(FinancialMath.Calculation calculation,String id) {
        return calculation.values().stream().filter(x->x.definition().key().equals(id)).findFirst().orElseThrow();
    }

    private static CorporateAction action(Context c,Price p,ActionKind kind,int id,java.time.Instant published,
                                          java.time.Instant effective,int next,int prior) {
        return new CorporateAction(new UUID(32,id),1,null,kind,ActionStatus.EFFECTIVE,c.issuer(),p.security(),published,published,
                effective,END,END,"fixture-action",new ActionTerms(BigDecimal.valueOf(next),BigDecimal.valueOf(prior),
                null,null,null,null,null,null,null,null));
    }
}
