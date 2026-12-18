package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.util.List;

import com.zerored.sentinel.intelligence.Measures.Definition;
import com.zerored.sentinel.intelligence.Measures.Output;
import com.zerored.sentinel.intelligence.Measures.Result;
import com.zerored.sentinel.intelligence.Measures.Reason;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.intelligence.Measures.Nature.*;
import static com.zerored.sentinel.intelligence.Measures.Reason.*;
import static com.zerored.sentinel.intelligence.Measures.PRECISION;

final class FinancialOutput {
    private final Output out=new Output();
    final Sector sector;
    private boolean applies=true;

    FinancialOutput(Sector sector) {this.sector=sector;}
    List<Result> result(){return out.list();}
    FinancialOutput use(boolean value){applies=value;return this;}

    void report(Code code,BigDecimal value) {
        put("reported_"+key(code),"reported or compatible de-accumulated "+key(code),unit(code.dimension()),
                value,MISSING_INPUT,REPORTED,SectorMath.applicable(code,sector));
    }
    void ratio(String key,String formula,BigDecimal numerator,BigDecimal denominator) {
        number(key,formula,divide(numerator,denominator),"ratio",badDenominator(denominator));
    }
    void perShare(String key,String formula,BigDecimal a,BigDecimal b) {
        number(key,formula,divide(a,b),"INR/share",badDenominator(b));
    }
    void growth(String key,FinancialPeriods.Frame now,FinancialPeriods.Frame base,Code code) {
        number(key,"current / positive compatible base - 1",growth(now,base,code),"fraction",
                compatible(now,base,code)&&Math.abs(now.days()-base.days())<=3?badDenominator(base.value(code)):INCOMPATIBLE_BASIS);
    }
    void money(String key,String formula,BigDecimal v){number(key,formula,v,"INR",MISSING_INPUT);}
    void number(String key,String formula,BigDecimal v,String unit){number(key,formula,v,unit,MISSING_INPUT);}
    void number(String key,String formula,BigDecimal v,String unit,Reason reason){put(key,formula,unit,v,reason,DERIVED,applies);}
    private void put(String key,String formula,String unit,BigDecimal v,Reason reason,
                     com.zerored.sentinel.intelligence.Measures.Nature nature,boolean allowed) {
        out.add(new Definition(key,"SNT05-1",formula,unit,nature),null,allowed?v:null,allowed?reason:NOT_APPLICABLE);
    }

    static Reason badDenominator(BigDecimal x){return x!=null&&x.signum()<=0?INVALID_DENOMINATOR:MISSING_INPUT;}
    static String key(Code code){return code.name().toLowerCase(java.util.Locale.ROOT);}
    static String unit(Dimension dimension) {
        return switch(dimension){case MONEY->"INR";case SHARES->"shares";case RATE->"fraction";case MONEY_PER_SHARE->"INR/share";
            case MONEY_PER_UNIT->"INR/declared-unit";case COUNT->"declared-unit";case DAYS->"days";case TEXTUAL_BASIS->"label";};
    }
    static boolean compatible(FinancialPeriods.Frame a,FinancialPeriods.Frame b,Code code) {
        var x=a.values().get(code);var y=b.values().get(code);
        return a.context().equals(b.context())&&x!=null&&y!=null&&FinancialPeriods.compatible(x.evidence().getFirst(),y.evidence().getFirst());
    }
    static BigDecimal growth(FinancialPeriods.Frame a,FinancialPeriods.Frame b,Code code) {
        return compatible(a,b,code)&&Math.abs(a.days()-b.days())<=3?diff(divide(a.value(code),b.value(code)),BigDecimal.ONE):null;
    }
    static BigDecimal first(BigDecimal a,BigDecimal b){return a==null?b:a;}
    static BigDecimal positive(BigDecimal a){return a!=null&&a.signum()>0?a:null;}
    static BigDecimal nonnegative(BigDecimal a){return a!=null&&a.signum()>=0?a:null;}
    static BigDecimal add(BigDecimal... values){BigDecimal sum=BigDecimal.ZERO;for(var value:values){if(value==null)return null;sum=sum.add(value);}return sum;}
    static BigDecimal diff(BigDecimal a,BigDecimal b){return a==null||b==null?null:a.subtract(b);}
    static BigDecimal product(BigDecimal a,BigDecimal b){return a==null||b==null?null:a.multiply(b);}
    static BigDecimal divide(BigDecimal a,BigDecimal b){return a==null||positive(b)==null?null:a.divide(b,PRECISION);}
    static BigDecimal n(long value){return BigDecimal.valueOf(value);}
}
