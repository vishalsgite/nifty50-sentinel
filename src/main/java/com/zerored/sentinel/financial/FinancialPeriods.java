package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.intelligence.Measures.PRECISION;

public final class FinancialPeriods {
    public enum Target { QUARTER, YTD, HALF, YEAR, TTM }
    record Term(BigDecimal number,List<Fact> evidence) {}
    record Frame(Context context,LocalDate from,LocalDate end,Map<Code,Term> values) {
        BigDecimal value(Code code) {var term=values.get(code);return term==null?null:term.number();}
        List<UUID> ids() {return values.values().stream().flatMap(t->t.evidence().stream()).map(Fact::id).distinct().sorted().toList();}
        List<Fact> proof() {return values.values().stream().flatMap(t->t.evidence().stream()).distinct().toList();}
        long days(){return ChronoUnit.DAYS.between(from,end);}
    }

    private final List<Statement> statements;
    private final Context context;
    private final Cut witnessedCut;

    public FinancialPeriods(List<Statement> statements,Context context) {
        this(statements,context,null);
    }

    static FinancialPeriods witnessed(List<Statement> statements,Context context,Cut cut) {
        return new FinancialPeriods(statements,context,cut);
    }

    private FinancialPeriods(List<Statement> statements,Context context,Cut witnessedCut) {
        if(statements.size()>160||context==null||statements.stream().anyMatch(s->!context.equals(s.context()))) {
            throw new IllegalArgumentException("Mixed or unbounded financial statement series");
        }
        this.statements=List.copyOf(statements);
        this.context=context;
        this.witnessedCut=witnessedCut;
    }

    FinancialPeriods asOf(Cut cut) {
        boolean storeProvedMarketAvailability=cut.equals(witnessedCut);
        var marketDate=LocalDate.ofInstant(cut.market(),com.zerored.sentinel.history.History.EXCHANGE_ZONE);
        var eligible=new ArrayList<Statement>();
        for (var statement : statements) {
            if (statement.period().endExclusive().isAfter(marketDate)) continue;
            var facts=new EnumMap<Code,Fact>(Code.class);
            statement.facts().forEach((code,fact) -> {
                if (visible(fact,cut,storeProvedMarketAvailability)) facts.put(code,fact);
            });
            var segments=statement.segments().stream().filter(fact -> visible(fact,cut,storeProvedMarketAvailability)).toList();
            eligible.add(new Statement(context,statement.period(),facts,segments));
        }
        return new FinancialPeriods(eligible,context,storeProvedMarketAvailability?cut:null);
    }

    private static boolean visible(Fact fact,Cut cut,boolean storeProvedMarketAvailability) {
        return fact.publicationUpper()!=null && fact.receivedAt()!=null && fact.knownAt()!=null && fact.retainUntil()!=null
                && !fact.publicationUpper().isAfter(fact.receivedAt()) && !fact.receivedAt().isAfter(fact.knownAt())
                && fact.publicationUpper().isBefore(cut.knowledge()) && fact.knownAt().isBefore(cut.knowledge())
                && fact.retainUntil().isAfter(cut.knowledge())
                && (storeProvedMarketAvailability || fact.publicationUpper().isBefore(cut.market()));
    }

    Frame select(LocalDate end,Target target) {
        if(end==null||target==null)throw new IllegalArgumentException("Financial period unavailable");
        var last=at(end);
        if(last==null)return new Frame(context,end,end,Map.of());
        var period=last.period();
        return switch(target) {
            case QUARTER -> quarter(period.fiscalStart(),period.quarter());
            case TTM -> trailing(period.fiscalStart(),period.quarter(),4);
            case HALF -> period.quarter()!=2&&period.quarter()!=4?new Frame(context,end,end,Map.of())
                    :period.quarter()==2?cumulative(period.fiscalStart(),2,Target.HALF):trailing(period.fiscalStart(),4,2);
            case YEAR -> period.quarter()==4?cumulative(period.fiscalStart(),4,Target.YEAR):new Frame(context,end,end,Map.of());
            case YTD -> cumulative(period.fiscalStart(),period.quarter(),Target.YTD);
        };
    }

    private Frame quarter(LocalDate start,int q) {
        LocalDate from=start.plusMonths(3L*(q-1)),end=start.plusMonths(3L*q);
        var out=new EnumMap<Code,Term>(Code.class);
        for(var code:Code.values()) {
            Fact discrete=fact(start,q,PeriodKind.QUARTER,code);
            Fact total=reportedCumulative(start,q,code);
            if(discrete!=null) {
                if(discrete.normalized()!=null)out.put(code,term(discrete));
            } else if(total!=null&&total.normalized()!=null) {
                if(q==1||code.kind()==Kind.STOCK)out.put(code,term(total));
                else if(code.kind()==Kind.FLOW) {
                    Fact prior=reportedCumulative(start,q-1,code);
                    if(prior!=null&&prior.normalized()!=null&&compatible(total,prior)) {
                        out.put(code,new Term(total.normalized().subtract(prior.normalized()),List.of(prior,total)));
                    }
                }
            }
        }
        return new Frame(context,from,end,Map.copyOf(out));
    }

    private Frame cumulative(LocalDate start,int q,Target target) {
        var out=new EnumMap<Code,Term>(Code.class);
        var derived=trailing(start,q,q);
        for(var code:Code.values()) {
            Fact reported=switch(target) {
                case HALF -> first(fact(start,q,PeriodKind.HALF,code),fact(start,q,PeriodKind.YTD,code));
                case YEAR -> first(fact(start,q,PeriodKind.YEAR,code),fact(start,q,PeriodKind.YTD,code));
                default -> reportedCumulative(start,q,code);
            };
            if(reported!=null) {
                if(reported.normalized()!=null)out.put(code,term(reported));
            } else if(derived.values().containsKey(code))out.put(code,derived.values().get(code));
        }
        return new Frame(context,start,start.plusMonths(3L*q),Map.copyOf(out));
    }

    private Frame trailing(LocalDate fy,int q,int count) {
        var quarters=new ArrayList<Frame>();
        LocalDate begin=fy;
        int quarter=q;
        for(int i=0;i<count;i++) {
            quarters.addFirst(quarter(begin,quarter));
            if(--quarter==0){begin=begin.minusYears(1);quarter=4;}
        }
        var out=new EnumMap<Code,Term>(Code.class);
        for(var code:Code.values()) {
            if(code.kind()==Kind.STOCK) {
                var latest=quarters.getLast().values().get(code);
                if(latest!=null)out.put(code,latest);
                continue;
            }
            boolean weighted=code==Code.BASIC_WEIGHTED_SHARES||code==Code.DILUTED_WEIGHTED_SHARES;
            if(code.kind()!=Kind.FLOW&&!weighted&&code!=Code.ORDINARY_DIVIDEND_PER_SHARE)continue;
            var evidence=new ArrayList<Fact>();
            BigDecimal sum=BigDecimal.ZERO;
            long days=0;
            boolean complete=true;
            for(var frame:quarters) {
                var value=frame.values().get(code);
                if(value==null || !evidence.isEmpty()&&!compatible(evidence.getFirst(),value.evidence().getFirst())) {complete=false;break;}
                evidence.addAll(value.evidence());
                days+=frame.days();
                sum=sum.add(weighted?value.number().multiply(BigDecimal.valueOf(frame.days())):value.number());
            }
            if(complete)out.put(code,new Term(weighted?sum.divide(BigDecimal.valueOf(days),PRECISION):sum,
                    List.copyOf(evidence.stream().distinct().toList())));
        }
        return new Frame(context,quarters.getFirst().from(),quarters.getLast().end(),Map.copyOf(out));
    }

    private Fact reportedCumulative(LocalDate fy,int q,Code code) {
        if(q==4)return first(fact(fy,q,PeriodKind.YEAR,code),fact(fy,q,PeriodKind.YTD,code));
        if(q==2)return first(fact(fy,q,PeriodKind.HALF,code),fact(fy,q,PeriodKind.YTD,code));
        return fact(fy,q,PeriodKind.YTD,code);
    }

    private Fact fact(LocalDate fy,int q,PeriodKind kind,Code code) {
        Fact value=null;
        for(var statement:statements) {
            var period=statement.period();
            if(period.fiscalStart().equals(fy)&&period.quarter()==q&&period.kind()==kind&&statement.fact(code)!=null) {
                if(value!=null)throw new IllegalArgumentException("Ambiguous filing scope");
                value=statement.fact(code);
            }
        }
        return value;
    }

    private Statement at(LocalDate end) {
        return statements.stream().filter(s->s.period().endExclusive().equals(end)).max(java.util.Comparator
                .comparing(s -> s.period().kind()==PeriodKind.QUARTER)).orElse(null);
    }

    static boolean compatible(Fact a,Fact b) {
        return a.input().definition().equals(b.input().definition())
                &&java.util.Objects.equals(a.input().physicalUnit(),b.input().physicalUnit())
                &&java.util.Objects.equals(a.input().shareBasis(),b.input().shareBasis());
    }

    private static Fact first(Fact a,Fact b) {return a!=null?a:b;}
    private static Term term(Fact value) {return new Term(value.normalized(),List.of(value));}

    Fact latestShareCount(java.time.Instant market) {
        return statements.stream().map(s->s.fact(Code.OUTSTANDING_SHARES)).filter(java.util.Objects::nonNull)
                .filter(f->f.input().effectiveAt()!=null&&!f.input().effectiveAt().isAfter(market))
                .max(java.util.Comparator.comparing((Fact f)->f.input().effectiveAt(),
                        java.util.Comparator.naturalOrder()).thenComparing(Fact::knownAt)).orElse(null);
    }
}
