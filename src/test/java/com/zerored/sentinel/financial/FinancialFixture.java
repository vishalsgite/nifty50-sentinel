package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.zerored.sentinel.financial.FinancialFacts.*;

final class FinancialFixture {
    static final Instant CUT=Instant.parse("2024-06-14T10:00:00Z");
    static final Instant RELEASE=CUT.minusSeconds(7200);
    static final LocalDate END=LocalDate.of(2024,4,1);
    static final String CLASS=ValuationMath.RAW_COMMON;
    private FinancialFixture() {}

    static Context context(int i,Sector sector) {
        return new Context(new UUID(4,i),new UUID(5,i),"group-"+i,sector,"synthetic-v1",Scope.CONSOLIDATED,"IND-AS","INR","fixture-v1");
    }

    static Input input(Code c,long value) {
        return new Input(c,BigDecimal.valueOf(value),switch(c.dimension()) {
            case MONEY->Unit.INR;
            case SHARES->Unit.SHARES;
            case RATE->Unit.PERCENT;
            case MONEY_PER_SHARE->Unit.INR_PER_SHARE;
            case COUNT->Unit.COUNT;
            default->throw new IllegalArgumentException("Not in fixture");
        },0,"fixture-definition",null,c.dimension()==Dimension.COUNT?"units":null,
                c==Code.OUTSTANDING_SHARES?RELEASE:null,
                c.dimension()==Dimension.SHARES||c.dimension()==Dimension.MONEY_PER_SHARE||c==Code.ORDINARY_PARENT_EARNINGS
                        ||c==Code.DILUTED_ORDINARY_EARNINGS?CLASS:null,false);
    }

    static Fact fact(Input input,Context c,int ordinal) {
        return new Fact(new UUID(c.issuer().getLeastSignificantBits(),ordinal*1000L+input.code().ordinal()),null,new UUID(99,ordinal),
                input,input.normalized(c),RELEASE,RELEASE.plusSeconds(1),RELEASE.plusSeconds(2),"synthetic-filing-"+ordinal,CUT.plusSeconds(3600));
    }

    static Statement period(Context c,LocalDate fiscal,int q,PeriodKind kind,int ordinal,Input... facts) {
        var p=new Period(fiscal,kind==PeriodKind.QUARTER?fiscal.plusMonths(3L*(q-1)):fiscal,fiscal.plusMonths(3L*q),q,kind);
        var mapped=new EnumMap<Code,Fact>(Code.class);
        for(var input:facts)mapped.put(input.code(),fact(input,c,ordinal));
        return new Statement(c,p,mapped,List.of());
    }

    static List<Statement> corpus(Context context,int i) {
        var rows=new ArrayList<Statement>();
        for(int q=0;q<12;q++) {
            int profit=i%5==0?-4*(i+q+1):(i+q+12)*18;
            int a=8_000+i*300+q*50;
            int eq=i%11==0?-600:4_000+i*110+q*22;
            var fields=new EnumMap<Code,Long>(Code.class);
            fields.putAll(Map.ofEntries(Map.entry(Code.OPERATING_REVENUE,2_100L+i*40+q*18),Map.entry(Code.NET_PROFIT,(long)profit),
                    Map.entry(Code.ORDINARY_PARENT_EARNINGS,(long)profit),Map.entry(Code.OPERATING_PROFIT,800L+i*11),
                    Map.entry(Code.EBIT,630L+i*11),Map.entry(Code.EBITDA,750L+i*15),Map.entry(Code.COST_OF_SALES,1_300L+i*10),
                    Map.entry(Code.TAX_EXPENSE,70L),Map.entry(Code.PROFIT_BEFORE_TAX,(long)profit+70),Map.entry(Code.ASSETS,(long)a),
                    Map.entry(Code.EQUITY,(long)eq),Map.entry(Code.PARENT_COMMON_EQUITY,(long)eq),Map.entry(Code.LIABILITIES,(long)a-eq),
                    Map.entry(Code.CURRENT_ASSETS,1900L+i*30),Map.entry(Code.CURRENT_LIABILITIES,650L+i*2),
                    Map.entry(Code.INVENTORY,200L+i*7),Map.entry(Code.RECEIVABLES,200L+i*8),Map.entry(Code.PAYABLES,140L+i*4),
                    Map.entry(Code.PURCHASES,1500L+i*10),Map.entry(Code.INTEREST_EXPENSE,150L+i*2),Map.entry(Code.CFO,600L+i*8),
                    Map.entry(Code.GROSS_CAPEX,180L+i*23),Map.entry(Code.BASIC_WEIGHTED_SHARES,80L+i*5),
                    Map.entry(Code.OUTSTANDING_SHARES,100L+i*5),Map.entry(Code.LONG_DEBT,1500L+i*150),
                    Map.entry(Code.SHORT_DEBT,250L+i*6),Map.entry(Code.LEASE_DEBT,15L),Map.entry(Code.PREFERRED_CLAIMS,0L),
                    Map.entry(Code.NONCONTROLLING_EQUITY,45L+i),Map.entry(Code.LIQUID_NONOPERATING_INVESTMENTS,20L),
                    Map.entry(Code.UNRESTRICTED_CASH,200L+i),Map.entry(Code.FREE_FLOAT,40L+i%25),
                    Map.entry(Code.ORDINARY_DIVIDEND_PER_SHARE,2L),Map.entry(Code.COMMON_DIVIDENDS,30L)));
            switch(context.sector()) {
                case BANK,LENDER -> {
                    fields.put(Code.INTEREST_INCOME,350L+i*10);fields.put(Code.BANK_INTEREST_EXPENSE,100L+i*4);
                    fields.put(Code.GROSS_NPA,35L);fields.put(Code.GROSS_ADVANCES,2_900L+i*40);
                    if(context.sector()==Sector.BANK){fields.put(Code.CASA_DEPOSITS,30L);fields.put(Code.TOTAL_DEPOSITS,100L);}
                }
                case INSURANCE -> {fields.put(Code.APE,200L+i);fields.put(Code.VNB,45L+i);fields.put(Code.SOLVENCY,185L);}
                case ASSET_MANAGER -> {fields.put(Code.AUM,10_000L+i*200);fields.put(Code.FEE_INCOME,100L+i*4);}
                case TECHNOLOGY -> {fields.put(Code.CONSTANT_CURRENCY_REVENUE_GROWTH,10L+i%20);fields.put(Code.ATTRITION,9L);}
                case AUTOMOTIVE,ENERGY,MATERIALS,CONSUMER -> fields.put(Code.SALES_UNITS,100L+i*4+q*3);
                case INFRASTRUCTURE -> {fields.put(Code.ORDER_INFLOW,550L+i);fields.put(Code.EXECUTION_REVENUE,370L);}
                case PHARMA -> fields.put(Code.RD_EXPENDITURE,300L+i);
                case TELECOM -> {fields.put(Code.SERVICE_REVENUE,340L+i*6);fields.put(Code.AVERAGE_SUBSCRIBERS,120L+i*6);}
                default -> { }
            }
            if(i%7==0)fields.remove(Code.NONCONTROLLING_EQUITY);
            if(i%9==0&&q==10)fields.remove(Code.CFO);
            rows.add(period(context,END.minusYears(3-q/4),q%4+1,PeriodKind.QUARTER,q+1,
                    fields.entrySet().stream().map(e->input(e.getKey(),e.getValue())).toArray(Input[]::new)));
        }
        return List.copyOf(rows);
    }

    static Price price(Context c,long value) {
        return new Price(new UUID(7,c.issuer().getLeastSignificantBits()),new UUID(8,c.issuer().getLeastSignificantBits()),
                c.issuer(),BigDecimal.valueOf(value),CUT.minusSeconds(2),CUT.minusSeconds(1),CLASS,"synthetic-observation");
    }
}
