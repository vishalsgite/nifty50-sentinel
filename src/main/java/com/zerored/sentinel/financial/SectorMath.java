package com.zerored.sentinel.financial;

import java.math.BigDecimal;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialOutput.*;

final class SectorMath {
    private SectorMath() {}

    static boolean industrial(Sector sector) {
        return sector!=Sector.BANK&&sector!=Sector.LENDER&&sector!=Sector.INSURANCE&&sector!=Sector.ASSET_MANAGER;
    }

    static boolean applicable(Code code,Sector sector) {
        boolean credit=sector==Sector.BANK||sector==Sector.LENDER;
        return switch(code) {
            case INTEREST_INCOME,BANK_INTEREST_EXPENSE,REPORTED_NIM,AVG_EARNING_ASSETS,GROSS_NPA,NET_NPA,GROSS_ADVANCES,
                 NET_ADVANCES,CREDIT_PROVISIONS,AVG_GROSS_ADVANCES,ELIGIBLE_PROVISIONS,REPORTED_CAR,REPORTED_CET1,
                 CET1_CAPITAL,TOTAL_CAPITAL,RISK_WEIGHTED_ASSETS,HQLA,OUTFLOWS_30D,BANK_NONINTEREST_INCOME,
                 BANK_OPERATING_EXPENSE,DISBURSEMENTS,AVG_FUNDING_LIABILITIES,REPORTED_ASSET_YIELD,
                 REPORTED_FUNDING_COST,STAGE3_RATIO,MATCHED_ALM_INFLOWS,MATCHED_ALM_OUTFLOWS -> credit;
            case TOTAL_DEPOSITS,CASA_DEPOSITS -> sector==Sector.BANK;
            case PREMIUM_INCOME,NEW_BUSINESS_PREMIUM,APE,VNB,EMBEDDED_VALUE,PERSISTENCY,SOLVENCY,CLAIMS,
                 INSURANCE_EXPENSES,EARNED_PREMIUM -> sector==Sector.INSURANCE;
            case AUM,NET_AUM_FLOW,FEE_INCOME -> sector==Sector.ASSET_MANAGER;
            case CONSTANT_CURRENCY_REVENUE_GROWTH,BOOKINGS,GEOGRAPHY_REVENUE,FOREIGN_CURRENCY_REVENUE,
                 OFFSHORE_MIX,ATTRITION,UTILIZATION -> sector==Sector.TECHNOLOGY;
            case PRODUCTION_UNITS,SALES_UNITS,REALIZATION_PER_UNIT -> sector==Sector.ENERGY||sector==Sector.MATERIALS
                    ||sector==Sector.AUTOMOTIVE||sector==Sector.CONSUMER;
            case PROCESSING_MARGIN_PER_UNIT,THROUGHPUT,PERIOD_CAPACITY,GENERATION_MWH,CAPACITY_MW_HOURS,SEGMENT_CASH_COST
                    -> sector==Sector.ENERGY||sector==Sector.MATERIALS;
            case ORDER_BOOK,ORDER_INFLOW,EXECUTION_REVENUE,CONTRACTED_BOOKINGS,COLLECTED_CASH -> sector==Sector.INFRASTRUCTURE;
            case REPORTED_CONSUMER_VOLUME_GROWTH -> sector==Sector.CONSUMER;
            case RD_EXPENDITURE,OCCUPIED_BED_DAYS,AVAILABLE_BED_DAYS -> sector==Sector.PHARMA;
            case SERVICE_REVENUE,AVERAGE_SUBSCRIBERS,CHURN -> sector==Sector.TELECOM;
            case COST_OF_SALES,GROSS_PROFIT,EBITDA,EBIT,LEASE_DEBT,INVESTED_CAPITAL,INVENTORY,PURCHASES -> industrial(sector);
            default -> true;
        };
    }

    static void derive(FinancialOutput out,FinancialPeriods.Frame f,FinancialPeriods.Frame priorQuarter) {
        var sector=out.sector;
        var credit=sector==Sector.BANK||sector==Sector.LENDER;
        var annual=f.days()>=360&&f.days()<=366;
        var nii=diff(f.value(Code.INTEREST_INCOME),f.value(Code.BANK_INTEREST_EXPENSE));
        out.use(credit);
        out.money("net_interest_income","reported interest income less reported interest expense",nii);
        out.number("qualified_nim","reported NIM or full-year NII / matched average earning assets",
                first(f.value(Code.REPORTED_NIM),annual?divide(nii,f.value(Code.AVG_EARNING_ASSETS)):null),"fraction");
        out.ratio("gnpa_ratio","gross NPA / gross advances",nonnegative(f.value(Code.GROSS_NPA)),f.value(Code.GROSS_ADVANCES));
        out.ratio("nnpa_ratio","net NPA / net advances",nonnegative(f.value(Code.NET_NPA)),f.value(Code.NET_ADVANCES));
        out.ratio("provision_coverage","eligible provisions / gross NPA",f.value(Code.ELIGIBLE_PROVISIONS),f.value(Code.GROSS_NPA));
        out.ratio("credit_cost","annual credit provisions / average gross advances",annual?f.value(Code.CREDIT_PROVISIONS):null,f.value(Code.AVG_GROSS_ADVANCES));
        out.number("capital_adequacy","reported ratio or eligible total capital / risk-weighted assets",
                first(f.value(Code.REPORTED_CAR),divide(f.value(Code.TOTAL_CAPITAL),f.value(Code.RISK_WEIGHTED_ASSETS))),"fraction");
        out.number("cet1_ratio","reported ratio or CET1 capital / risk-weighted assets",
                first(f.value(Code.REPORTED_CET1),divide(f.value(Code.CET1_CAPITAL),f.value(Code.RISK_WEIGHTED_ASSETS))),"fraction");
        out.ratio("liquidity_coverage","HQLA / qualified net 30-day outflows",f.value(Code.HQLA),f.value(Code.OUTFLOWS_30D));
        out.ratio("bank_cost_income","operating expenses / NII plus non-interest income",f.value(Code.BANK_OPERATING_EXPENSE),
                add(nii,f.value(Code.BANK_NONINTEREST_INCOME)));
        out.growth("advances_yoy",f,priorQuarter,Code.GROSS_ADVANCES);
        out.number("lender_reported_spread","reported asset yield less reported funding cost",
                diff(f.value(Code.REPORTED_ASSET_YIELD),f.value(Code.REPORTED_FUNDING_COST)),"fraction");
        out.money("funding_bucket_gap","dated matched ALM inflows less outflows",
                sameTerms(f,Code.MATCHED_ALM_INFLOWS,Code.MATCHED_ALM_OUTFLOWS)
                        ?diff(f.value(Code.MATCHED_ALM_INFLOWS),f.value(Code.MATCHED_ALM_OUTFLOWS)):null);
        out.use(sector==Sector.BANK);
        out.ratio("casa_ratio","CASA deposits / total deposits",f.value(Code.CASA_DEPOSITS),f.value(Code.TOTAL_DEPOSITS));
        out.ratio("credit_deposit_ratio","gross advances / total deposits",f.value(Code.GROSS_ADVANCES),f.value(Code.TOTAL_DEPOSITS));
        out.growth("deposit_yoy",f,priorQuarter,Code.TOTAL_DEPOSITS);
        out.use(sector==Sector.INSURANCE);
        out.ratio("new_business_margin","compatible VNB / APE",f.value(Code.VNB),f.value(Code.APE));
        out.ratio("claims_ratio","incurred claims / earned premium",f.value(Code.CLAIMS),f.value(Code.EARNED_PREMIUM));
        out.ratio("combined_ratio","compatible claims and insurance expenses / earned premium",
                add(f.value(Code.CLAIMS),f.value(Code.INSURANCE_EXPENSES)),f.value(Code.EARNED_PREMIUM));
        out.use(sector==Sector.ASSET_MANAGER).growth("fee_income_yoy",f,priorQuarter,Code.FEE_INCOME);
        out.use(sector==Sector.TECHNOLOGY).ratio("foreign_currency_revenue_mix","qualified foreign-currency exposure in INR / operating sales",
                f.value(Code.FOREIGN_CURRENCY_REVENUE),f.value(Code.OPERATING_REVENUE));
        out.use(sector==Sector.INFRASTRUCTURE).ratio("book_to_bill","order inflow / qualified execution revenue",
                f.value(Code.ORDER_INFLOW),f.value(Code.EXECUTION_REVENUE));
        out.use(applicable(Code.SALES_UNITS,sector)).growth("reported_sales_volume_yoy",f,priorQuarter,Code.SALES_UNITS);
        out.use(sector==Sector.ENERGY||sector==Sector.MATERIALS);
        matchedOperatingRatio(out,f,"throughput_utilization","throughput / compatible period capacity",Code.THROUGHPUT,Code.PERIOD_CAPACITY);
        matchedOperatingRatio(out,f,"generation_load","actual generation / available energy capacity",Code.GENERATION_MWH,Code.CAPACITY_MW_HOURS);
        out.use(sector==Sector.PHARMA);
        out.ratio("rd_intensity","research expenditure / operating sales",f.value(Code.RD_EXPENDITURE),f.value(Code.OPERATING_REVENUE));
        matchedOperatingRatio(out,f,"bed_occupancy","occupied / available bed-days",Code.OCCUPIED_BED_DAYS,Code.AVAILABLE_BED_DAYS);
        out.use(sector==Sector.TELECOM);
        long months=java.time.temporal.ChronoUnit.MONTHS.between(f.from(),f.end());
        out.number("arpu_monthly_approximation","matched service revenue / average subscribers / covered months",
                months>0&&sameTerms(f,Code.SERVICE_REVENUE,Code.AVERAGE_SUBSCRIBERS)
                        ?divide(f.value(Code.SERVICE_REVENUE),product(f.value(Code.AVERAGE_SUBSCRIBERS),n(months))):null,"INR/subscriber/month");
    }

    private static void matchedOperatingRatio(FinancialOutput out,FinancialPeriods.Frame f,String key,String formula,Code a,Code b) {
        out.ratio(key,formula,sameTerms(f,a,b)?f.value(a):null,f.value(b));
    }

    private static boolean sameTerms(FinancialPeriods.Frame f,Code a,Code b) {
        var x=f.values().get(a);var y=f.values().get(b);
        if(x==null||y==null)return false;
        var prior=x.evidence().getFirst().input();
        var next=y.evidence().getFirst().input();
        return prior.definition().equals(next.definition())&&java.util.Objects.equals(prior.physicalUnit(),next.physicalUnit());
    }
}
