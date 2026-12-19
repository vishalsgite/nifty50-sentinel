
package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import com.zerored.sentinel.intelligence.Measures.Reason;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.financial.FinancialContractTest.metric;
import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialFixture.*;
import static org.assertj.core.api.Assertions.*;

class FinancialSectorOracleTest {
    private static final LocalDate YEAR_START=LocalDate.of(2023,4,1);

    @Test void bankAndLenderRatiosMatchHandDerivedAnnualDenominators() {
        for(var sector:List.of(Sector.BANK,Sector.LENDER)) {
            var entity=context(51,sector);
            var result=fullYear(entity,
                    input(Code.INTEREST_INCOME,120),input(Code.BANK_INTEREST_EXPENSE,70),
                    input(Code.AVG_EARNING_ASSETS,2500),input(Code.NET_NPA,20),input(Code.NET_ADVANCES,500),
                    input(Code.GROSS_NPA,50),input(Code.ELIGIBLE_PROVISIONS,15),
                    input(Code.CREDIT_PROVISIONS,30),input(Code.AVG_GROSS_ADVANCES,1000),
                    input(Code.TOTAL_CAPITAL,150),input(Code.RISK_WEIGHTED_ASSETS,1250),input(Code.CET1_CAPITAL,100),
                    input(Code.HQLA,132),input(Code.OUTFLOWS_30D,100),input(Code.BANK_OPERATING_EXPENSE,40),
                    input(Code.BANK_NONINTEREST_INCOME,30),input(Code.REPORTED_ASSET_YIELD,9),input(Code.REPORTED_FUNDING_COST,5),
                    input(Code.MATCHED_ALM_INFLOWS,120),input(Code.MATCHED_ALM_OUTFLOWS,100));
            exact(result,"qualified_nim","fraction","0.02");
            exact(result,"capital_adequacy","fraction","0.12");
            exact(result,"cet1_ratio","fraction","0.08");
            exact(result,"nnpa_ratio","ratio","0.04");
            exact(result,"provision_coverage","ratio","0.3");
            exact(result,"credit_cost","ratio","0.03");
            exact(result,"liquidity_coverage","ratio","1.32");
            exact(result,"bank_cost_income","ratio","0.5");
            exact(result,"lender_reported_spread","fraction","0.04");
            exact(result,"funding_bucket_gap","INR","20");
            assertThat(metric(result,"claims_ratio").reason()).isEqualTo(Reason.NOT_APPLICABLE);
        }

        var bank=context(52,Sector.BANK);
        var quarter=period(bank,YEAR_START,1,PeriodKind.QUARTER,1,
                input(Code.INTEREST_INCOME,120),input(Code.BANK_INTEREST_EXPENSE,70),
                input(Code.AVG_EARNING_ASSETS,2500),input(Code.HQLA,132),input(Code.OUTFLOWS_30D,0));
        var q=calculate(quarter,FinancialPeriods.Target.QUARTER);
        assertThat(metric(q,"qualified_nim").reason()).isEqualTo(Reason.MISSING_INPUT);
        assertThat(metric(q,"liquidity_coverage").reason()).isEqualTo(Reason.INVALID_DENOMINATOR);
    }

    @Test void insurerTechnologyEnergyAndHealthcareRatiosUseTheirDeclaredInputBasis() {
        var insurer=fullYear(context(53,Sector.INSURANCE),input(Code.CLAIMS,50),input(Code.INSURANCE_EXPENSES,30),
                input(Code.EARNED_PREMIUM,125));
        exact(insurer,"claims_ratio","ratio","0.4");
        exact(insurer,"combined_ratio","ratio","0.64");
        assertThat(metric(insurer,"throughput_utilization").reason()).isEqualTo(Reason.NOT_APPLICABLE);

        var technology=fullYear(context(54,Sector.TECHNOLOGY),
                input(Code.FOREIGN_CURRENCY_REVENUE,50),input(Code.OPERATING_REVENUE,200));
        exact(technology,"foreign_currency_revenue_mix","ratio","0.25");

        var energy=fullYear(context(55,Sector.ENERGY),input(Code.THROUGHPUT,120),input(Code.PERIOD_CAPACITY,150),
                input(Code.GENERATION_MWH,900),input(Code.CAPACITY_MW_HOURS,1000));
        exact(energy,"throughput_utilization","ratio","0.8");
        exact(energy,"generation_load","ratio","0.9");

        var incompatible=fullYear(context(56,Sector.ENERGY),input(Code.THROUGHPUT,120),
                new Input(Code.PERIOD_CAPACITY,new BigDecimal("150"),Unit.COUNT,0,"fixture-definition",null,
                        "tonnes",null,null,false));
        assertThat(metric(incompatible,"throughput_utilization").reason()).isEqualTo(Reason.MISSING_INPUT);

        var healthcare=fullYear(context(57,Sector.PHARMA),
                input(Code.OCCUPIED_BED_DAYS,300),input(Code.AVAILABLE_BED_DAYS,400));
        exact(healthcare,"bed_occupancy","ratio","0.75");
    }

    @Test void reportedEpsComparisonsAndOperatingMarginUseCompatibleQuarters() {
        var company=context(58,Sector.INDUSTRIAL);
        var twoQuartersBack=period(company,YEAR_START,2,PeriodKind.QUARTER,1,input(Code.REPORTED_BASIC_EPS,2));
        var preceding=period(company,YEAR_START,3,PeriodKind.QUARTER,2,input(Code.REPORTED_BASIC_EPS,4));
        var priorYear=period(company,YEAR_START.minusYears(1),4,PeriodKind.QUARTER,3,input(Code.REPORTED_BASIC_EPS,3),
                input(Code.GROSS_PROFIT,600),input(Code.OPERATING_REVENUE,1500));
        var current=period(company,YEAR_START,4,PeriodKind.QUARTER,4,input(Code.REPORTED_BASIC_EPS,6),
                input(Code.GROSS_PROFIT,900),input(Code.OPERATING_REVENUE,1800),input(Code.EBIT,300),
                input(Code.DEPRECIATION_AMORTIZATION,45),input(Code.DILUTED_ORDINARY_EARNINGS,120),
                input(Code.DILUTED_WEIGHTED_SHARES,60),input(Code.OUTSTANDING_SHARES,100));
        var result=FinancialMath.calculate(new FinancialPeriods(List.of(twoQuartersBack,preceding,priorYear,current),company),
                current.period().endExclusive(),FinancialPeriods.Target.QUARTER,new Cut(CUT,CUT),
                price(company,150),Duration.ofSeconds(5),List.of());
        exact(result,"reported_basic_eps_qoq","fraction","0.5");
        exact(result,"reported_basic_eps_yoy","fraction","1");
        exact(result,"reported_basic_eps_qoq_amount","INR/share","2");
        exact(result,"reported_basic_eps_acceleration","fraction","-0.5");
        exact(result,"gross_profit_margin_change_pp","percentage-points","10");
        exact(result,"ebitda_from_ebit","INR","345");
        exact(result,"diluted_eps","INR/share","2");
        exact(result,"effective_ordinary_shares","shares","100");

        var missing=calculate(current,FinancialPeriods.Target.QUARTER);
        assertThat(metric(missing,"reported_basic_eps_yoy").reason()).isEqualTo(Reason.INCOMPATIBLE_BASIS);
        assertThat(metric(missing,"effective_ordinary_shares").reason()).isEqualTo(Reason.UNQUALIFIED_SOURCE);
    }

    @Test void annualReturnOnInvestedCapitalAndTelecomUnitsMatchHandDerivedReferences() {
        var company=context(59,Sector.INDUSTRIAL);
        var rows=new java.util.ArrayList<Statement>();
        for(int quarter=1;quarter<=4;quarter++) {
            rows.add(period(company,YEAR_START,quarter,PeriodKind.QUARTER,quarter,
                    input(Code.EBIT,50),input(Code.INVESTED_CAPITAL,1100)));
            rows.add(period(company,YEAR_START.minusYears(1),quarter,PeriodKind.QUARTER,quarter+4,
                    input(Code.EBIT,45),input(Code.INVESTED_CAPITAL,900)));
        }
        var annual=period(company,YEAR_START,4,PeriodKind.YEAR,9,input(Code.OPERATING_TAX_RATE,25));
        rows.add(annual);
        var result=FinancialMath.calculate(new FinancialPeriods(rows,company),annual.period().endExclusive(),
                FinancialPeriods.Target.YEAR,new Cut(CUT,CUT),null,Duration.ofSeconds(5),List.of());
        exact(result,"nopat","INR","150");
        exact(result,"roic","ratio","0.15");

        var carrier=context(60,Sector.TELECOM);
        // Both inputs describe the same subscriber population. Revenue is still denominated in INR.
        var revenue=new Input(Code.SERVICE_REVENUE,new BigDecimal("12000"),Unit.INR,0,"retail-mobile",null,
                "active-subscribers",null,null,false);
        var subscribers=new Input(Code.AVERAGE_SUBSCRIBERS,new BigDecimal("100"),Unit.COUNT,0,"retail-mobile",null,
                "active-subscribers",null,null,false);
        var telecom=fullYear(carrier,revenue,subscribers);
        exact(telecom,"arpu_monthly_approximation","INR/subscriber/month","10");
        assertThat(metric(telecom,"roic").reason()).isEqualTo(Reason.MISSING_INPUT);
        var mismatched=fullYear(carrier,revenue,input(Code.AVERAGE_SUBSCRIBERS,100));
        assertThat(metric(mismatched,"arpu_monthly_approximation").reason()).isEqualTo(Reason.MISSING_INPUT);
    }

    private static FinancialMath.Calculation fullYear(Context context,Input... inputs) {
        return calculate(period(context,YEAR_START,4,PeriodKind.YEAR,1,inputs),FinancialPeriods.Target.YEAR);
    }

    private static FinancialMath.Calculation calculate(Statement statement,FinancialPeriods.Target target) {
        return FinancialMath.calculate(new FinancialPeriods(List.of(statement),statement.context()),statement.period().endExclusive(),
                target,new Cut(CUT,CUT),null,Duration.ofSeconds(5),List.of());
    }

    private static void exact(FinancialMath.Calculation calculation,String definition,String unit,String value) {
        var actual=metric(calculation,definition);
        assertThat(actual.definition().version()).isEqualTo("SNT05-1");
        assertThat(actual.definition().unit()).isEqualTo(unit);
        assertThat(actual.reason()).isNull();
        assertThat(actual.value()).isEqualByComparingTo(value);
        assertThat(calculation.factIds()).isNotEmpty();
    }
}
