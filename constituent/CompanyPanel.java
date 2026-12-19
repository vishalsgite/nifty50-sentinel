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
class CompanyPanel {
    static final int SESSIONS=52, LENGTH=160, N=50;
    static final Instant FIRST=Instant.parse("2027-03-01T03:45:00Z");
    static final String VERSION="SNT09A-1";
    record Scenario(String name,long seed,double rho) {}
    record Measurement(int minute, int publicationSeconds, String missing, BigDecimal lostWeight,
                       List<Map<String,BigDecimal>> technical, List<BigDecimal> returns,
                       List<BigDecimal> points, List<BigDecimal> weights) {}

    public static void main(String[] args) throws Exception {
        var mapper=ReferenceFormat.mapper();
        Path input=Path.of("fixtures/reference/synthetic-50-v1.json");
        var members=mapper.readValue(Files.readAllBytes(input),Artifact.class).slices().getFirst().members();
        if (members.size()!=N) throw new IllegalStateException();
        for (var scenario:List.of(new Scenario("null",912781,0),new Scenario("momentum",912823,.72),
                new Scenario("reversion",912871,-.72))) {
            try (var out=Files.newBufferedWriter(Path.of("var/09a/"+scenario.name()+".jsonl"))) {
                for (int day=0;day<SESSIONS;day++) {
                    Instant start=FIRST.plus(Duration.ofDays(day));
                    long[][] pennies=path(scenario,day,members);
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

    // Cash and the independently shocked index share a factor. No basket value enters the index path.
    private static long[][] path(Scenario s,int day,List<Member> members) {
        var common=new Random(s.seed()*1000+day);
        var index=new Random(s.seed()*2000+day);
        var stock=new Random(s.seed()*3000+day);
        var sectors=members.stream().map(Member::sectorId).distinct().sorted().toList();
        long[][] p=new long[LENGTH+1][N+1];
        double[] lag=new double[N+1];
        for(int i=0;i<N;i++) p[0][i]=10000+stock.nextInt(40000);
        p[0][N]=2000000+index.nextInt(100000);
        double vol=1;
        double[] previous=new double[N+1];
        for(int t=1;t<=LENGTH;t++) {
            double z=common.nextGaussian(), factor=common.nextGaussian();
            double sigma=.00055*vol*(day%12<6?.8:1.3)*(t<55?1.25:.9);
            var bySector=new TreeMap<String,Double>();
            for(String sector:sectors) bySector.put(sector,stock.nextGaussian());
            var next=new double[N+1];
            double rho=s.rho()*(day%12<6?1:.85);
            for(int i=0;i<=N;i++) {
                double shock=i==N ? .65*z+.55*index.nextGaussian()+rho*.8*previous[0] :
                        .65*z+.55*factor+.45*bySector.get(members.get(i).sectorId())+.8*stock.nextGaussian();
                // Ring leader's previous standardized shock affects its neighbor only on signal paths.
                double transmission=i==N?0:.42*rho*previous[(i+N-1)%N];
                lag[i]=rho*lag[i]+sigma*(shock+transmission);
                next[i]=shock;
                p[t][i]=Math.round(p[t-1][i]*(1+lag[i]));
            }
            previous=next;
            vol=Math.sqrt(.10+.78*vol*vol+.12*vol*vol*z*z);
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
                    null,null,null,m.position().fraction(),price(p,0,i),BasketMath.Crossing.NONE,null,null,null));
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
        var result=BasketMath.evaluate(new BasketMath.Policy(N,5,ZERO),BasketMath.Tier.B,inputs,null,
                price(p,first,N),price(p,end,N));
        if(result.tier()!=BasketMath.Tier.B) throw new IllegalStateException();
        var names=new HashMap<UUID,BasketMath.Name>();
        for(var n:result.companies()) names.put(n.input().listing(),n);
        return new Measurement(minute,delay,absent<0?null:ids.get(absent).toString(),
                absent<0?ZERO:members.get(absent).position().fraction(),technical,
                ids.stream().map(i->names.get(i).simple()).toList(),
                ids.stream().map(i->names.get(i).points()).toList(),
                ids.stream().map(i->names.get(i).weight()).toList());
    }
}
