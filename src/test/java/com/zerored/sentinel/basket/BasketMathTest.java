package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.basket.BasketMath.*;
import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.*;

class BasketMathTest {
    static Input row(int id,int start,Integer end,int quantity,String weight,Crossing crossing) {
        return new Input(new UUID(0,id),"sector"+(id%3),valueOf(start),end==null?null:valueOf(end),valueOf(2L*quantity),
                new BigDecimal("0.5"),ONE,new BigDecimal(weight),null,crossing,valueOf(2),valueOf(id),valueOf(id));
    }
    static Result calc(Tier tier,List<Input> rows) {
        return evaluate(new Policy(rows.size(),1,ZERO),tier,rows,TEN,valueOf(100),new BigDecimal("100.23"));
    }
    @Test void workedExampleAndMissingHeavyweight() {
        var first=row(1,100,102,4,"0.4",Crossing.NONE);
        var r=calc(Tier.A,List.of(first,row(2,100,99,6,"0.6",Crossing.NONE)));
        assertThat(r.reconstructedStart()).isEqualByComparingTo("100");
        assertThat(r.reconstructedEnd()).isEqualByComparingTo("100.2");
        assertThat(r.companies().getFirst().points()).isEqualByComparingTo("0.8");
        assertThat(r.companies().getLast().points()).isEqualByComparingTo("-0.6");
        assertThat(r.intervalResidual()).isEqualByComparingTo("0.03");
        assertThat(r.basket().breadth().net()).isEqualByComparingTo("0");
        assertThat(r.basket().breadth().weightedNet()).isEqualByComparingTo("-0.2");
        assertThat(r.basket().concentration().heavySignedPressure()).isEqualByComparingTo("-0.006");
        var missing=calc(Tier.A,List.of(first,row(2,100,null,6,"0.6",Crossing.NONE)));
        assertThat(missing.basket().points()).isEqualByComparingTo("0.8");
        assertThat(missing.basket().coveredWeight()).isEqualByComparingTo("0.4");
        assertThat(missing.basket().breadth().missingWeight()).isEqualByComparingTo("0.6");
        assertThat(missing.basket().breadth().advanceDecline()).isNull();
        assertThat(missing.intervalResidual()).isNull();
        assertThat(missing.reconstructedEnd()).isNull();
    }
    @Test void fiftyNamesIndependentDecimalAccountingAndAllMasks() {
        for (int missing=0;missing<=50;missing++) {
            var rows=new ArrayList<Input>();
            BigDecimal points=ZERO;
            for (int i=1;i<=50;i++) {
                int change=i%5-2;
                rows.add(row(i,100,i<=missing?null:100+change,2,"0.02",Crossing.NONE));
                if (i>missing) points=points.add(valueOf(change*2L).movePointLeft(1));
            }
            for (var tier:Tier.values()) {
                var r=evaluate(new Policy(50,5,ZERO),tier,rows,TEN,valueOf(1000),valueOf(1003));
                assertThat(r.basket().available()).isEqualTo(50-missing);
                assertThat(r.basket().breadth().missing()).isEqualTo(missing);
                assertThat(r.basket().breadth().up()+r.basket().breadth().down()+r.basket().breadth().flat()).isEqualTo(50-missing);
                if (tier==Tier.D||missing==50) {
                    assertThat(r.basket().points()).isNull();
                    continue;
                }
                assertThat(r.basket().points()).isEqualByComparingTo(points);
                assertThat(r.basket().coveredWeight()).isEqualByComparingTo(valueOf(2L*(50-missing),2));
                assertThat(r.sectors().values().stream().map(Distribution::points).filter(Objects::nonNull)
                        .reduce(ZERO,BigDecimal::add)).isEqualByComparingTo(points);
                for (var n:r.companies()) if (n.input().end()!=null)
                    assertThat(n.points()).isEqualByComparingTo(n.input().end().subtract(valueOf(100)).multiply(valueOf(2,1)));
                if (missing==0) {
                    assertThat(r.intervalResidual()).isEqualByComparingTo("3");
                    assertThat(r.basket().sampleSd().doubleValue()).isCloseTo(Math.sqrt(.01/49),within(1e-15));
                    assertThat(r.basket().conditionalWeightedSd().doubleValue()).isCloseTo(Math.sqrt(.0002),within(1e-15));
                    assertThat(r.basket().concentration().weightHhi()).isEqualByComparingTo(".02");
                    assertThat(r.basket().breadth().flat()).isEqualTo(10);
                    assertThat(r.basket().rvolCount()).isEqualTo(50);
                    assertThat(r.basket().aboveNormalVolume()).isEqualTo(49);
                    assertThat(r.basket().volume()).isEqualByComparingTo("1275");
                    assertThat(r.status()).isEqualTo(switch(tier) {
                        case A->"EXACT"; case B->"WEIGHT_ESTIMATE"; default->"LAGGED_PROXY";
                    });
                } else assertThat(r.intervalResidual()).isNull();
            }
        }
    }
    @Test void completeProjectionAndRoundedEvidence() {
        var a=new Input(new UUID(0,1),"X",valueOf(200),valueOf(220),null,null,null,new BigDecimal(".5"),
                valueOf(100),Crossing.NONE,null,null,null);
        var b=new Input(new UUID(0,2),"Y",valueOf(100),valueOf(90),null,null,null,new BigDecimal(".5"),
                valueOf(100),Crossing.NONE,null,null,null);
        assertThat(calc(Tier.B,List.of(a,b)).basket().points().doubleValue()).isCloseTo(10.0/3,within(1e-14));
        assertThat(calc(Tier.B,List.of(a,row(2,100,90,1,".5",Crossing.NONE))).tier()).isEqualTo(Tier.D);
        assertThat(calc(Tier.C,List.of(a,row(2,100,90,1,".49",Crossing.NONE))).tier()).isEqualTo(Tier.D);
        assertThatThrownBy(()->calc(Tier.B,List.of(a,a))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void continuityAndUnsupportedBoundaries() {
        for (var action:Crossing.values()) {
            var result=calc(Tier.A,List.of(row(1,100,50,4,".4",action),row(2,100,100,6,".6",Crossing.NONE)));
            switch (action) {
                case SPLIT,BONUS -> {
                    assertThat(result.basket().points()).isEqualByComparingTo(ZERO);
                    assertThat(result.basket().concentration().absolutePointHhi()).isNull();
                }
                case NONE,ORDINARY_DIVIDEND -> assertThat(result.basket().points()).isEqualByComparingTo("-20");
                default -> assertThat(result.intervalResidual()).isNull();
            }
        }
    }
    @Test void dependenceIncludingCommonShockOffsetSingularAndAlignment() {
        var a=new UUID(0,1); var b=new UUID(0,2);
        var exposures=Map.of(a,2d,b,2d);
        var membership=Map.of(a,"one",b,"two");
        var step=Duration.ofMinutes(1);
        for (double factor:new double[]{1,-1,0,1.00000000001}) {
            var samples=new ArrayList<Dependence.Sample>();
            for (int i=-2;i<=2;i++) samples.add(new Dependence.Sample(Instant.EPOCH.plusSeconds(i*60),
                    "basis",Map.of(a,i*.01,b,i*.01*factor),i*.005));
            var r=Dependence.calculate(samples,exposures,membership,5,5,step,"basis");
            assertThat(r.psd()).isTrue();
            assertThat(r.covariance()[0][1]).isCloseTo(.00025*factor,within(1e-16));
            assertThat(r.covariance()[3][4]).isCloseTo(.00025*factor,within(1e-16));
            assertThat(r.covariance()[0][2]).isCloseTo(.000125,within(1e-16));
            if (factor==0) assertThat(r.correlation()[0][1]).isNull();
            else assertThat(r.correlation()[0][1]).isCloseTo(Math.signum(factor),within(1e-14));
            assertThat(r.basketVariance()).isCloseTo(.001*Math.pow(1+factor,2),within(1e-15));
            samples.set(4,new Dependence.Sample(Instant.EPOCH.plusSeconds(120),"basis",Map.of(a,0d),0d));
            assertThat(Dependence.calculate(samples,exposures,membership,5,5,step,"basis").status()).isEqualTo("MISSING_RETURN");
            assertThat(Dependence.calculate(samples,exposures,membership,5,5,step.multipliedBy(2),"basis").status()).isEqualTo("MISALIGNED");
        }
        assertThat(Dependence.psd(new double[][]{{1,2},{2,1}})).isFalse();
    }
}
