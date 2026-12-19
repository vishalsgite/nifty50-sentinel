package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;

import com.zerored.sentinel.intelligence.Measures.Nature;
import com.zerored.sentinel.intelligence.Measures.Reason;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.financial.FinancialContractTest.metric;
import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialFixture.*;
import static org.assertj.core.api.Assertions.assertThat;

class FinancialReportedEvidenceTest {
    @Test void eachReportedDefinitionHasTypedNormalizationAndWithholdingEvidence() {
        var positive=EnumSet.noneOf(Code.class);
        var absent=EnumSet.noneOf(Code.class);
        var fiscal=END.minusYears(1);
        for(var sector:Sector.values()) {
            var context=context(sector.ordinal()+100,sector);
            var all=new java.util.ArrayList<Input>();
            for(var code:Code.values()) {
                Unit unit=switch(code.dimension()) {
                    case MONEY -> Unit.LAKH_INR;
                    case SHARES -> Unit.THOUSAND_SHARES;
                    case RATE -> Unit.BASIS_POINTS;
                    case MONEY_PER_SHARE -> Unit.INR_PER_SHARE;
                    case MONEY_PER_UNIT -> Unit.INR_PER_UNIT;
                    case COUNT -> Unit.COUNT;
                    default -> throw new AssertionError("Missing reported fixture for "+code);
                };
                boolean physical=unit==Unit.COUNT||unit==Unit.INR_PER_UNIT;
                all.add(new Input(code,new BigDecimal("12"),unit,0,"typed-fixture",null,physical?"fixture-units":null,
                        code==Code.OUTSTANDING_SHARES?RELEASE:null,unit==Unit.THOUSAND_SHARES||unit==Unit.INR_PER_SHARE?CLASS:null,false));
            }
            var reported=period(context,fiscal,1,PeriodKind.QUARTER,1,all.toArray(Input[]::new));
            var empty=period(context,fiscal,1,PeriodKind.QUARTER,2);
            for(var result:List.of(evaluate(reported),evaluate(empty))) {
                for(var code:Code.values()) {
                    String key="reported_"+code.name().toLowerCase(java.util.Locale.ROOT);
                    var measure=metric(result,key);
                    assertThat(measure.definition().version()).isEqualTo("SNT05-1");
                    assertThat(measure.definition().nature()).isEqualTo(Nature.REPORTED);
                    var expected=switch(code.dimension()) {
                        case MONEY -> List.of("INR","1200000");
                        case SHARES -> List.of("shares","12000");
                        case RATE -> List.of("fraction","0.0012");
                        case MONEY_PER_SHARE -> List.of("INR/share","12");
                        case MONEY_PER_UNIT -> List.of("INR/declared-unit","12");
                        case COUNT -> List.of("declared-unit","12");
                        default -> throw new AssertionError("Missing independent expectation for "+code);
                    };
                    assertThat(measure.definition().unit()).isEqualTo(expected.getFirst());
                    if(measure.reason()==Reason.NOT_APPLICABLE) {
                        assertThat(measure.value()).isNull();
                    } else if(result.factIds().isEmpty()) {
                        assertThat(measure.reason()).isEqualTo(Reason.MISSING_INPUT);
                        absent.add(code);
                    } else {
                        assertThat(measure.reason()).as("%s in %s",code,sector).isNull();
                        assertThat(measure.value()).isEqualByComparingTo(expected.getLast());
                        assertThat(result.factIds()).contains(reported.fact(code).id());
                        positive.add(code);
                    }
                }
            }
        }
        assertThat(positive).containsExactlyInAnyOrder(Code.values());
        assertThat(absent).containsExactlyInAnyOrder(Code.values());
    }

    private static FinancialMath.Calculation evaluate(Statement statement) {
        return FinancialMath.calculate(new FinancialPeriods(List.of(statement),statement.context()),
                statement.period().endExclusive(),FinancialPeriods.Target.QUARTER,new Cut(CUT,CUT),
                null,Duration.ofSeconds(5),List.of());
    }
}
