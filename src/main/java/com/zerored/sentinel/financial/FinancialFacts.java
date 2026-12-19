package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceFormat;

public final class FinancialFacts {
    private FinancialFacts() {}

    public enum Scope { CONSOLIDATED, STANDALONE }
    public enum PeriodKind { QUARTER, YTD, HALF, YEAR }
    public enum Audit { AUDITED, REVIEWED, UNAUDITED, UNKNOWN }
    public enum Sector { INDUSTRIAL, BANK, LENDER, INSURANCE, ASSET_MANAGER, TECHNOLOGY, ENERGY, MATERIALS,
                         INFRASTRUCTURE, AUTOMOTIVE, CONSUMER, PHARMA, TELECOM, OTHER }
    public enum Dimension { MONEY, SHARES, RATE, MONEY_PER_SHARE, COUNT, MONEY_PER_UNIT, DAYS, TEXTUAL_BASIS }
    public enum Kind { FLOW, STOCK, AVERAGE, REPORTED_RATE, REPORTED_OPERATING }
    public enum Unit {
        INR(Dimension.MONEY,1), THOUSAND_INR(Dimension.MONEY,1000), LAKH_INR(Dimension.MONEY,100_000),
        CRORE_INR(Dimension.MONEY,10_000_000), MILLION_INR(Dimension.MONEY,1_000_000),
        BILLION_INR(Dimension.MONEY,1_000_000_000), NATIVE_MONEY(Dimension.MONEY,1),
        SHARES(Dimension.SHARES,1), THOUSAND_SHARES(Dimension.SHARES,1000), MILLION_SHARES(Dimension.SHARES,1_000_000),
        FRACTION(Dimension.RATE,1), PERCENT(Dimension.RATE,0,-2), PERCENTAGE_POINTS(Dimension.RATE,0,-2),
        BASIS_POINTS(Dimension.RATE,0,-4), INR_PER_SHARE(Dimension.MONEY_PER_SHARE,1),
        INR_PER_UNIT(Dimension.MONEY_PER_UNIT,1), COUNT(Dimension.COUNT,1), DAYS(Dimension.DAYS,1);

        public final Dimension dimension;
        private final BigDecimal scale;
        Unit(Dimension d,long m) {this.dimension=d;this.scale=BigDecimal.valueOf(m);}
        Unit(Dimension d,long ignored,int decimals) {this.dimension=d;this.scale=BigDecimal.ONE.scaleByPowerOfTen(decimals);}
        public BigDecimal normalize(BigDecimal x) {return x.multiply(scale);}
    }

    public enum Code {
        REVENUE, OPERATING_REVENUE, OTHER_INCOME, SEGMENT_EXTERNAL_REVENUE, COST_OF_SALES, GROSS_PROFIT, OPERATING_PROFIT,
        EBITDA, EBIT, DEPRECIATION_AMORTIZATION, PROFIT_BEFORE_TAX, TAX_EXPENSE, NET_PROFIT, PARENT_PROFIT,
        ORDINARY_PARENT_EARNINGS, DILUTED_ORDINARY_EARNINGS, NONCONTROLLING_PROFIT,
        ASSETS, CURRENT_ASSETS, NONCURRENT_ASSETS, LIABILITIES, CURRENT_LIABILITIES, NONCURRENT_LIABILITIES,
        EQUITY, PARENT_COMMON_EQUITY, CASH_EQUIVALENTS, UNRESTRICTED_CASH, LIQUID_NONOPERATING_INVESTMENTS,
        SHORT_DEBT, LONG_DEBT, LEASE_DEBT, PREFERRED_CLAIMS, NONCONTROLLING_EQUITY, INVESTED_CAPITAL,
        INVENTORY, RECEIVABLES, PAYABLES, GOODWILL, INTANGIBLES, PURCHASES, INTEREST_EXPENSE,
        CFO, CFI, CFF, GROSS_CAPEX, COMMON_DIVIDENDS,
        BASIC_WEIGHTED_SHARES, DILUTED_WEIGHTED_SHARES, OUTSTANDING_SHARES,
        REPORTED_BASIC_EPS, REPORTED_DILUTED_EPS, ORDINARY_DIVIDEND_PER_SHARE,
        OPERATING_TAX_RATE, FREE_FLOAT, PROMOTER_OWNERSHIP, INSTITUTION_OWNERSHIP, PUBLIC_OWNERSHIP,
        FPI_OWNERSHIP, PLEDGE_FRACTION,
        INTEREST_INCOME, BANK_INTEREST_EXPENSE, REPORTED_NIM, AVG_EARNING_ASSETS, GROSS_NPA,
        NET_NPA, GROSS_ADVANCES, NET_ADVANCES, TOTAL_DEPOSITS, CASA_DEPOSITS, CREDIT_PROVISIONS,
        AVG_GROSS_ADVANCES, ELIGIBLE_PROVISIONS, REPORTED_CAR, REPORTED_CET1, CET1_CAPITAL, TOTAL_CAPITAL,
        RISK_WEIGHTED_ASSETS, HQLA, OUTFLOWS_30D, BANK_NONINTEREST_INCOME, BANK_OPERATING_EXPENSE,
        AUM, DISBURSEMENTS, AVG_FUNDING_LIABILITIES, REPORTED_ASSET_YIELD, REPORTED_FUNDING_COST, STAGE3_RATIO,
        MATCHED_ALM_INFLOWS, MATCHED_ALM_OUTFLOWS,
        PREMIUM_INCOME, NEW_BUSINESS_PREMIUM, APE, VNB, EMBEDDED_VALUE, PERSISTENCY, SOLVENCY,
        CLAIMS, INSURANCE_EXPENSES, EARNED_PREMIUM, FEE_INCOME, NET_AUM_FLOW,
        CONSTANT_CURRENCY_REVENUE_GROWTH, BOOKINGS, GEOGRAPHY_REVENUE, FOREIGN_CURRENCY_REVENUE,
        OFFSHORE_MIX, EMPLOYEE_COUNT, ATTRITION, UTILIZATION,
        PRODUCTION_UNITS, SALES_UNITS, REALIZATION_PER_UNIT, PROCESSING_MARGIN_PER_UNIT,
        THROUGHPUT, PERIOD_CAPACITY, GENERATION_MWH, CAPACITY_MW_HOURS, SEGMENT_PROFIT,
        SEGMENT_CASH_COST, ORDER_BOOK, ORDER_INFLOW, EXECUTION_REVENUE, REPORTED_CONSUMER_VOLUME_GROWTH,
        RD_EXPENDITURE, OCCUPIED_BED_DAYS, AVAILABLE_BED_DAYS, SERVICE_REVENUE, AVERAGE_SUBSCRIBERS,
        CHURN, CONTRACTED_BOOKINGS, COLLECTED_CASH, GUIDANCE_LOW, GUIDANCE_HIGH;

        public Kind kind() {
            return switch(this) {
                case ASSETS,CURRENT_ASSETS,NONCURRENT_ASSETS,LIABILITIES,CURRENT_LIABILITIES,NONCURRENT_LIABILITIES,
                     EQUITY,PARENT_COMMON_EQUITY,CASH_EQUIVALENTS,UNRESTRICTED_CASH,LIQUID_NONOPERATING_INVESTMENTS,
                     SHORT_DEBT,LONG_DEBT,LEASE_DEBT,PREFERRED_CLAIMS,NONCONTROLLING_EQUITY,INVESTED_CAPITAL,
                     INVENTORY,RECEIVABLES,PAYABLES,GOODWILL,INTANGIBLES,OUTSTANDING_SHARES,GROSS_NPA,NET_NPA,
                     GROSS_ADVANCES,NET_ADVANCES,TOTAL_DEPOSITS,CASA_DEPOSITS,ELIGIBLE_PROVISIONS,CET1_CAPITAL,TOTAL_CAPITAL,
                     RISK_WEIGHTED_ASSETS,HQLA,AUM,EMBEDDED_VALUE,ORDER_BOOK,EMPLOYEE_COUNT -> Kind.STOCK;
                case BASIC_WEIGHTED_SHARES,DILUTED_WEIGHTED_SHARES,AVG_EARNING_ASSETS,AVG_GROSS_ADVANCES,
                     AVG_FUNDING_LIABILITIES,AVERAGE_SUBSCRIBERS -> Kind.AVERAGE;
                case OPERATING_TAX_RATE,FREE_FLOAT,PROMOTER_OWNERSHIP,INSTITUTION_OWNERSHIP,PUBLIC_OWNERSHIP,
                     FPI_OWNERSHIP,PLEDGE_FRACTION,REPORTED_NIM,REPORTED_CAR,REPORTED_CET1,REPORTED_ASSET_YIELD,
                     REPORTED_FUNDING_COST,STAGE3_RATIO,PERSISTENCY,SOLVENCY,CONSTANT_CURRENCY_REVENUE_GROWTH,
                     OFFSHORE_MIX,ATTRITION,UTILIZATION,REPORTED_CONSUMER_VOLUME_GROWTH,CHURN -> Kind.REPORTED_RATE;
                case REPORTED_BASIC_EPS,REPORTED_DILUTED_EPS,ORDINARY_DIVIDEND_PER_SHARE,REALIZATION_PER_UNIT,
                     PROCESSING_MARGIN_PER_UNIT,GUIDANCE_LOW,GUIDANCE_HIGH,MATCHED_ALM_INFLOWS,MATCHED_ALM_OUTFLOWS
                     -> Kind.REPORTED_OPERATING;
                default -> Kind.FLOW;
            };
        }

        public Dimension dimension() {
            if (kind()==Kind.REPORTED_RATE) return Dimension.RATE;
            return switch(this) {
                case BASIC_WEIGHTED_SHARES,DILUTED_WEIGHTED_SHARES,OUTSTANDING_SHARES -> Dimension.SHARES;
                case REPORTED_BASIC_EPS,REPORTED_DILUTED_EPS,ORDINARY_DIVIDEND_PER_SHARE -> Dimension.MONEY_PER_SHARE;
                case REALIZATION_PER_UNIT,PROCESSING_MARGIN_PER_UNIT -> Dimension.MONEY_PER_UNIT;
                case EMPLOYEE_COUNT,PRODUCTION_UNITS,SALES_UNITS,THROUGHPUT,PERIOD_CAPACITY,GENERATION_MWH,CAPACITY_MW_HOURS,
                     OCCUPIED_BED_DAYS,AVAILABLE_BED_DAYS,AVERAGE_SUBSCRIBERS -> Dimension.COUNT;
                default -> Dimension.MONEY;
            };
        }
    }

    public record Period(LocalDate fiscalStart,LocalDate from,LocalDate endExclusive,int quarter,PeriodKind kind) {
        public Period {
            if(fiscalStart==null||from==null||endExclusive==null||kind==null||quarter<1||quarter>4
                    ||!from.isBefore(endExclusive)||!endExclusive.equals(fiscalStart.plusMonths(3L*quarter))
                    ||!(kind==PeriodKind.QUARTER?from.equals(fiscalStart.plusMonths(3L*(quarter-1))):from.equals(fiscalStart))
                    ||kind==PeriodKind.HALF&&quarter!=2||kind==PeriodKind.YEAR&&quarter!=4) {
                throw new IllegalArgumentException("Unsupported fiscal period shape");
            }
        }
    }

    public record Context(UUID company,UUID issuer,String reportingEntity,Sector sector,String taxonomyEdition,
                          Scope scope,String regime,String currency,String statementBasis) {
        public Context {
            if(company==null||issuer==null||sector==null||scope==null||!label(reportingEntity)||!label(taxonomyEdition)
                    ||!label(regime)||!label(statementBasis)||!ReferenceFormat.matches(currency,"[A-Z]{3}")) {
                throw new IllegalArgumentException("Unqualified accounting context");
            }
        }
        public boolean rupees() {return "INR".equals(currency);}
    }

    public record Input(Code code,BigDecimal value,Unit unit,int reportedScale,String definition,
                        String segment,String physicalUnit,Instant effectiveAt,String shareBasis,boolean withdrawn) {
        public Input {
            if(code==null||unit==null||unit.dimension!=code.dimension()||reportedScale<0||reportedScale>12||!label(definition)
                    ||segment!=null&&!label(segment)||physicalUnit!=null&&!label(physicalUnit)
                    ||shareBasis!=null&&!label(shareBasis)||effectiveAt!=null&&!ReferenceFormat.instant(effectiveAt)
                    ||withdrawn!=(value==null)||value!=null&&(!ReferenceFormat.numeric(value)||value.stripTrailingZeros().scale()>reportedScale
                    ||!ReferenceFormat.numeric(unit.normalize(value)))
                    ||(code.dimension()==Dimension.COUNT||code.dimension()==Dimension.MONEY_PER_UNIT)&&!label(physicalUnit)
                    ||code==Code.OUTSTANDING_SHARES&&!withdrawn&&(effectiveAt==null||!label(shareBasis))) {
                throw new IllegalArgumentException("Invalid reported fact");
            }
            if(value!=null&&value.signum()<0 && (code.dimension()==Dimension.COUNT||code.dimension()==Dimension.SHARES)) {
                throw new IllegalArgumentException("Shares and counts cannot be negative");
            }
        }
        public BigDecimal normalized(Context context) {
            if(withdrawn||((unit.dimension==Dimension.MONEY||unit.dimension==Dimension.MONEY_PER_UNIT
                    ||unit.dimension==Dimension.MONEY_PER_SHARE)&&!context.rupees()))return null;
            return unit.normalize(value);
        }
        public BigDecimal halfUnit() {return unit.normalize(BigDecimal.ONE.scaleByPowerOfTen(-reportedScale)).divide(BigDecimal.TWO);}
        String key() {return code+"/"+(segment==null?"":segment);}
    }

    public record Filing(int schemaVersion,String source,String document,int version,UUID predecessor,Context context,
                         Period period,Audit audit,Instant announcementUpper,Instant availableUpper,
                         LocalDate publicationDate,List<Input> facts) {
        public Filing {
            if(schemaVersion!=1||source==null||!source.startsWith("synthetic-")||!label(source)||!label(document)||version<1
                    ||(version==1)!=(predecessor==null)||context==null||period==null||audit==null
                    ||(announcementUpper!=null&&!ReferenceFormat.instant(announcementUpper))
                    ||(availableUpper!=null&&(!ReferenceFormat.instant(availableUpper)||announcementUpper==null
                        ||availableUpper.isBefore(announcementUpper)))
                    ||(availableUpper==null&&publicationDate==null)||facts==null||facts.isEmpty()||facts.size()>250) {
                throw new IllegalArgumentException("Invalid structured filing");
            }
            facts=List.copyOf(facts);
            if(facts.stream().map(Input::key).distinct().count()!=facts.size())throw new IllegalArgumentException("Duplicate fact key");
        }
    }

    public record Fact(UUID id,UUID predecessor,UUID filingId,Input input,BigDecimal normalized,
                       Instant publicationUpper,Instant receivedAt,Instant knownAt,String document,Instant retainUntil) {}
    public record Statement(Context context,Period period,Map<Code,Fact> facts,List<Fact> segments) {
        public Statement {facts=Map.copyOf(facts);segments=List.copyOf(segments);}
        public Fact fact(Code code) {return facts.get(code);}
    }
    public record Cut(Instant market,Instant knowledge) {
        public Cut {
            if(!ReferenceFormat.instant(market)||!ReferenceFormat.instant(knowledge)||knowledge.isBefore(market)) {
                throw new IllegalArgumentException("Invalid financial cutoff");
            }
        }
        public String mode() {return market.equals(knowledge)?"POINT_IN_TIME_SYNTHETIC":"RETROSPECTIVE_SYNTHETIC";}
    }
    public record Price(UUID listing,UUID security,UUID issuer,BigDecimal value,Instant marketAt,Instant knownAt,
                        String shareBasis,String revision,Instant marketUpper) {
        /** Use this overload only for an input whose market instant is exact. */
        public Price(UUID listing,UUID security,UUID issuer,BigDecimal value,Instant marketAt,Instant knownAt,
                     String shareBasis,String revision) {
            this(listing,security,issuer,value,marketAt,knownAt,shareBasis,revision,marketAt);
        }
    }
    public record NormalizedPeriod(Context context,LocalDate from,LocalDate end,List<UUID> factIds,
                                   Map<Code,BigDecimal> values,Map<Code,List<UUID>> lineage) {
        public BigDecimal value(Code code){return values.get(code);}
    }

    static boolean label(String value) {return ReferenceFormat.matches(value,ReferenceFormat.LABEL);}
}
