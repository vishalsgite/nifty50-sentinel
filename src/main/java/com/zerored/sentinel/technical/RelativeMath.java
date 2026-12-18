package com.zerored.sentinel.technical;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.zerored.sentinel.intelligence.Measures.Output;
import com.zerored.sentinel.intelligence.Measures.Result;

import static com.zerored.sentinel.intelligence.Measures.Reason.*;
import static com.zerored.sentinel.technical.TechnicalMetric.*;

public final class RelativeMath {
    private RelativeMath() {}

    public record Return(String evidence,Instant from,Instant to,Instant available,String grid,String qualification,double value) {
        public Return {
            if (evidence==null||from==null||to==null||available==null||grid==null||qualification==null
                    ||!from.isBefore(to)||available.isBefore(to)||!Double.isFinite(value)) throw new IllegalArgumentException("Invalid paired return");
        }
    }

    public record Fit(Instant trainBefore,String version,int eligible,int offered,List<String> evidence,List<Result> values) {}
    public record Candidate(UUID company,Instant marketCut,Instant knowledgeCut,BigDecimal value) {}
    public record Rank(UUID company,BigDecimal middleRank,int eligible,int offered) {}

    public static Fit measured(Return subject,Return benchmark,Return peer,List<Return> historySubject,
                               List<Return> historyBenchmark,Instant trainBefore,TechnicalInputs.Cut cut,
                               int minimum,double varianceFloor) {
        if (trainBefore==null||trainBefore.isAfter(cut.market())||minimum<2||!(varianceFloor>0)
                ||!Double.isFinite(varianceFloor)||historySubject.size()>4096||historyBenchmark.size()>4096
                ||subject!=null&&trainBefore.isAfter(subject.from())) throw new IllegalArgumentException("Invalid fit policy");
        var out=new Output();
        double relative=matches(subject,benchmark,cut)?subject.value()-benchmark.value():Double.NaN;
        out.add(RELATIVE_BENCHMARK.definition,null,relative,NO_BENCHMARK);
        out.add(MARKET_ADJUSTED_RETURN.definition,null,relative,NO_BENCHMARK);
        out.add(RELATIVE_PEERS.definition,null,matches(subject,peer,cut)?subject.value()-peer.value():Double.NaN,NO_PEERS);
        var seen=index(historySubject);
        var evidence=new ArrayList<String>();
        var byDate=index(historyBenchmark).values().stream().sorted(Comparator.comparing(Return::to)).toList();
        int n=0;
        double sx=0,sy=0,m2x=0,m2y=0,co=0;
        for (Return x:byDate) {
            var y=seen.get(x.to());
            if (y==null||!x.to().isBefore(trainBefore)||!x.available().isBefore(trainBefore)||!y.available().isBefore(trainBefore)
                    ||!x.from().equals(y.from())||!x.grid().equals(y.grid())||!x.qualification().equals(y.qualification())
                    ||subject!=null&&(!subject.grid().equals(y.grid())||!subject.qualification().equals(y.qualification()))) continue;
            evidence.add(x.evidence()); evidence.add(y.evidence());
            double dx=x.value()-sx,dy=y.value()-sy;
            n++;
            sx+=dx/n; sy+=dy/n; m2x+=dx*(x.value()-sx); m2y+=dy*(y.value()-sy); co+=dx*(y.value()-sy);
        }
        double vx=n<minimum?Double.NaN:m2x/(n-1),vy=n<minimum?Double.NaN:m2y/(n-1);
        double cov=n<minimum?Double.NaN:co/(n-1);
        double beta=vx>=varianceFloor?cov/vx:Double.NaN;
        double corr=vx>=varianceFloor&&vy>=varianceFloor?Math.max(-1,Math.min(1,cov/Math.sqrt(vx)/Math.sqrt(vy))):Double.NaN;
        double residual=Double.isFinite(relative)?subject.value()-(sy-beta*sx)-beta*benchmark.value():Double.NaN;
        var reason=n<minimum?WARMUP:INVALID_DENOMINATOR;
        out.add(PAIRED_COUNT.definition,null,n,MISSING_INPUT);
        out.add(SAMPLE_COVARIANCE.definition,n,cov,reason);
        out.add(PEARSON.definition,n,corr,reason); out.add(BETA.definition,n,beta,reason);
        out.add(RESIDUAL.definition,n,residual,Double.isFinite(relative)?reason:NO_BENCHMARK);
        return new Fit(trainBefore,"aligned-sample-v1",n,Math.max(historySubject.size(),historyBenchmark.size()),
                List.copyOf(evidence),out.list());
    }

    public static List<Rank> rank(List<Candidate> scope,TechnicalInputs.Cut cut) {
        if (scope.size()>1000) throw new IllegalArgumentException("Rank pool exceeds cap");
        var distinct=new HashSet<UUID>();
        for (var candidate:scope) {
            if (!cut.market().equals(candidate.marketCut())||!cut.knowledge().equals(candidate.knowledgeCut())
                    ||candidate.company()==null||!distinct.add(candidate.company())) throw new IllegalArgumentException("Unsynchronized rank scope");
        }
        var eligible=scope.stream().filter(c->c.value()!=null).sorted(Comparator.comparing(Candidate::value)
                .thenComparing(Candidate::company)).toList();
        var ranks=new ArrayList<Rank>();
        for (int j=0;j<eligible.size();) {
            int end=j+1;
            while(end<eligible.size()&&eligible.get(j).value().compareTo(eligible.get(end).value())==0)end++;
            var mid=BigDecimal.valueOf(j+1L+end).divide(BigDecimal.TWO);
            for(int i=j;i<end;i++) ranks.add(new Rank(eligible.get(i).company(),mid,eligible.size(),scope.size()));
            j=end;
        }
        return List.copyOf(ranks);
    }

    private static boolean matches(Return a,Return b,TechnicalInputs.Cut cut) {
        return a!=null&&b!=null&&a.to().equals(cut.market())&&a.from().equals(b.from())&&a.to().equals(b.to())
                &&Objects.equals(a.grid(),b.grid())&&Objects.equals(a.qualification(),b.qualification())
                &&a.available().isBefore(cut.knowledge())&&b.available().isBefore(cut.knowledge());
    }
    private static java.util.Map<Instant,Return> index(List<Return> values) {
        var selected=new java.util.HashMap<Instant,Return>();
        for(var v:values) {
            var previous=selected.putIfAbsent(v.to(),v);
            if(previous!=null&&!previous.equals(v)) throw new IllegalArgumentException("Ambiguous train return at cut");
        }
        return selected;
    }
}
