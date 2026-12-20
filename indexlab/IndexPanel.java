package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.reference.ReferenceData.*;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.technical.TechnicalEngine;
import com.zerored.sentinel.technical.TechnicalInputs.*;
import static java.math.BigDecimal.*;


/** Independent invented paths. Uses Sentinel technical values and original-weight contributions. */
class IndexPanel {
    static final int SESSIONS=87, LENGTH=160, N=50;
    static final Instant FIRST=Instant.parse("2028-01-01T03:45:00Z");
    static final String VERSION="SNT09B-1";
    record Scenario(String name,long seed,double rho) {}
    record Measurement(int minute, int publicationSeconds, String missing, BigDecimal lostWeight,
                       List<Map<String,BigDecimal>> technical, List<BigDecimal> returns,
                       List<BigDecimal> points, List<BigDecimal> weights) {}

    public static void main(String[] args) throws Exception {
        var mapper=ReferenceFormat.mapper();
        Path input=Path.of("fixtures/reference/synthetic-50-v1.json");
        var members=mapper.readValue(Files.readAllBytes(input),Artifact.class).slices().getFirst().members();
        if (members.size()!=N) throw new IllegalStateException();
        for (var scenario:List.of(new Scenario("null",932213,0),new Scenario("exact",932201,.48),
                new Scenario("tracking",932209,-.48))) {
            try (var out=Files.newBufferedWriter(Path.of("var/09b/"+scenario.name()+(args.length==1?"-mutated":"")+".jsonl"))) {
                for (int day=0;day<(args.length==1?1:SESSIONS);day++) {
                    Instant start=FIRST.plus(Duration.ofDays(day));
                    long[][] pennies=path(scenario,day,members);
                    if(args.length==1 && args[0].equals("mutate") && day==0)
                        pennies[33][0]+=7900;
                    var features=new ArrayList<Measurement>();
                    for(int minute=32;minute<=88;minute+=8)
                        features.add(measure(members,pennies,day,start,minute));
                    out.write(mapper.writeValueAsString(new TreeMap<>(Map.of("version",VERSION,"scenario",scenario,
                            "start",start,"length",LENGTH,"prices",pennies,"measurements",features,
                            "listings",members.stream().map(m->m.primaryListing().id()).toList()))));
                    out.newLine();
                }
            }
        }
    }

    // Generate synthetic observations before running any analytical code.
    // Integer source oracle. Each block of 500 free-float shares yields one price multiple.
    static long oracle(long[] prices,List<Member> members) {
        long ticks=0;
        for(int i=0;i<N;i++) {
            long adjusted=members.get(i).position().adjustedShares().longValueExact();
            if(adjusted%500!=0) throw new IllegalStateException();
            ticks=Math.addExact(ticks,Math.multiplyExact(prices[i],adjusted/500));
        }
        return ticks;
    }

    private static long[][] path(Scenario s,int day,List<Member> members) {
        var random=new Random(s.seed()*1000+day);
        var observer=new Random(s.seed()*7000+day);
        var sectors=members.stream().map(Member::sectorId).distinct().sorted().toList();
        long[][] p=new long[LENGTH+1][N+1];
        for(int i=0;i<N;i++) p[0][i]=(i==49?160000:10000+random.nextInt(25000));
        p[0][N]=s.name().equals("tracking")?2600000:oracle(p[0],members);
        double vol=1,indexLag=0;
        double[] lag=new double[N];
        boolean high=day%8<4;
        for(int t=1;t<=LENGTH;t++) {
            double z=random.nextGaussian();
            var sector=new TreeMap<String,Double>();
            for(String key:sectors) sector.put(key,random.nextGaussian());
            double sigma=.00053*vol*(t<=55?1.25:.85);
            for(int i=0;i<N;i++) {
                double common=(high?.86:.10)*z;
                double group=(day%5==0?.95:.35)*sector.get(members.get(i).sectorId());
                if(i==49 && day%3==0) common=-common;
                double shock=common+group+(high?.43:.94)*random.nextGaussian();
                lag[i]=s.rho()*lag[i]+sigma*shock;
                p[t][i]=Math.round(p[t-1][i]*(1+lag[i]));
            }
            long change=oracle(p[t],members)-oracle(p[t-1],members);
            // Independent observer innovation, no forecast value enters this price series.
            if(s.name().equals("tracking")) {
                // A separate synthetic instrument. No realized company price enters its increments.
                double market=(high?.86:.10)*z;
                double groups=(day%5==0?.95:.35)*sector.values().stream()
                        .mapToDouble(Double::doubleValue).average().orElseThrow();
                indexLag=s.rho()*indexLag+sigma*(market+groups+.23*observer.nextGaussian());
                p[t][N]=Math.round(p[t-1][N]*(1+indexLag));
            } else {
                long noise=s.name().equals("exact")?0:Math.round(325*observer.nextGaussian());
                p[t][N]=p[t-1][N]+change+noise;
            }
            vol=Math.sqrt(.12+.75*vol*vol+.13*vol*vol*z*z);
        }
        return p;
    }

    private static BigDecimal price(long[][] p,int t,int i) { return valueOf(p[t][i],2); }

    private static Measurement measure(List<Member> members,long[][] p,int day,Instant start,int minute) {
        int end=minute-1, first=end-5;
        int slot=day*8+(minute-32)/8;
        int absent=slot%17==2?slot%N:-1;
        int delay=slot%23==4?62:slot%19==7?60:5;
        var inputs=new ArrayList<BasketMath.Input>();
        var ids=new ArrayList<UUID>();

        var technical=new ArrayList<Map<String,BigDecimal>>();
        var engine=new TechnicalEngine(Windows.defaults());
        for(int i=0;i<N;i++) {
            var m=members.get(i);
            var id=m.primaryListing().id();
            ids.add(id);

            inputs.add(new BasketMath.Input(id,m.sectorId(),price(p,first,i),i==absent?null:price(p,end,i),
                    m.position().sharesOutstanding(),m.position().investibleWeightFactor(),ONE,null,null,BasketMath.Crossing.NONE,null,null,null));
            if (i==absent) { technical.add(Map.of()); continue; }
            var series=new Series(m.companyId(),m.securityId(),id,Interval.MINUTE,Source.SYNTHETIC_FIXTURE,
                    Basis.CASH_RAW,"research-cash","research-calendar");
            var state=engine.start(series);
            for(int j=1;j<=end;j++) {
                Instant at=start.plusSeconds(60L*j);
                double open=p[j-1][i]/100.,close=p[j][i]/100.;
                state.accept(new Bar("bar-"+day+"-"+j,series,new UUID(8,1),at.minusSeconds(60),at,at.plusMillis(200),
                        j,LocalDate.ofInstant(start,ZoneOffset.UTC),day,"synthetic",j-1,LENGTH,open,Math.max(open,close),
                        Math.min(open,close),close,1000L+Math.abs(p[j][i]-p[j-1][i])*100L,true,LENGTH));
            }
            var at=start.plusSeconds(60L*end);
            var values=new TreeMap<String,BigDecimal>();
            for(var v:state.result(new Cut(at,at.plusSeconds(1)),null)) {
                String key=v.definition().key();
                if(Set.of("momentum","sma_distance").contains(key)&&!Integer.valueOf(20).equals(v.window())) continue;
                if(Set.of("rsi","sma_distance","momentum","range_position","realized_variance",
                        "interval_volume").contains(key) && v.value()!=null) values.put(key,v.value());
            }
            technical.add(values);
        }
        var result=BasketMath.evaluate(new BasketMath.Policy(N,5,ZERO),BasketMath.Tier.A,inputs,valueOf(500),
                price(p,first,N),price(p,end,N));
        if(result.tier()!=BasketMath.Tier.A) throw new IllegalStateException();
        var names=new HashMap<UUID,BasketMath.Name>();
        for(var n:result.companies()) names.put(n.input().listing(),n);
        return new Measurement(minute,delay,absent<0?null:ids.get(absent).toString(),
                absent<0?ZERO:members.get(absent).position().fraction(),technical,
                ids.stream().map(i->names.get(i).simple()).toList(),
                ids.stream().map(i->names.get(i).points()).toList(),
                ids.stream().map(i->names.get(i).weight()).toList());
    }
}
