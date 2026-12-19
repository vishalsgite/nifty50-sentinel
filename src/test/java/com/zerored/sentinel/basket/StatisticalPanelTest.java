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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Independent invented paths. Only Java produces the technical, sector and attribution measurements. */
@EnabledIfSystemProperty(named="sentinel.research.statistical",matches="true")
class StatisticalPanelTest {
    static final int SESSIONS=36, LENGTH=160, N=50;
    static final Instant FIRST=Instant.parse("2026-12-01T03:45:00Z");
    static final String VERSION="SNT08B-PATH-1";
    record Scenario(String name,long seed,double rho) {}
    record Measurement(int minute, int publicationSeconds, String missing, BigDecimal lostWeight,
                       List<BigDecimal> rsi, List<BigDecimal> returns, List<BigDecimal> points,
                       Map<String,BigDecimal> sector, BigDecimal breadth, BigDecimal hhi,
                       Double correlation,Double variance) {}

    @Test void panels() throws Exception {
        var mapper=ReferenceFormat.mapper();
        Path input=Path.of("fixtures/reference/synthetic-50-v1.json");
        var members=mapper.readValue(Files.readAllBytes(input),Artifact.class).slices().getFirst().members();
        assertThat(members).hasSize(N);
        for (var scenario:List.of(new Scenario("null",80301,0),new Scenario("momentum",80302,.72),
                new Scenario("reversion",80303,-.72))) {
            try (var out=Files.newBufferedWriter(Path.of("target/08b-"+scenario.name()+".jsonl"))) {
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
        double vol=1,lead=0;
        for(int t=1;t<=LENGTH;t++) {
            double z=common.nextGaussian(), factor=common.nextGaussian();
            double sigma=.00055*vol*(day%12<6?.8:1.3)*(t<55?1.25:.9);
            var bySector=new TreeMap<String,Double>();
            for(String sector:sectors) bySector.put(sector,stock.nextGaussian());
            double rho=s.rho()*(day%12<6?1:.85);
            for(int i=0;i<=N;i++) {
                double shock=i==N ? .65*z+.55*index.nextGaussian()+rho*.8*lead :
                        .65*z+.55*factor+.45*bySector.get(members.get(i).sectorId())+.8*stock.nextGaussian();
                lag[i]=rho*lag[i]+sigma*shock;
                p[t][i]=Math.round(p[t-1][i]*(1+lag[i]));
            }
            lead=factor;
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
        var groups=new TreeMap<UUID,String>();
        var rsi=new ArrayList<BigDecimal>();
        var engine=new TechnicalEngine(Windows.defaults());
        for(int i=0;i<N;i++) {
            var m=members.get(i);
            var id=m.primaryListing().id();
            ids.add(id);
            groups.put(id,m.sectorId());
            inputs.add(new BasketMath.Input(id,m.sectorId(),price(p,first,i),i==absent?null:price(p,end,i),
                    null,null,null,m.position().fraction(),price(p,0,i),BasketMath.Crossing.NONE,null,null,null));
            if (i==absent) { rsi.add(null); continue; }
            var series=new Series(m.companyId(),m.securityId(),id,Interval.MINUTE,Source.SYNTHETIC_FIXTURE,
                    Basis.CASH_RAW,"research-cash","research-calendar");
            var state=engine.start(series);
            for(int j=1;j<=end;j++) {
                Instant at=start.plusSeconds(60L*j);
                double open=p[j-1][i]/100.,close=p[j][i]/100.;
                state.accept(new Bar("bar-"+day+"-"+j,series,new UUID(8,1),at.minusSeconds(60),at,at.plusMillis(200),
                        j,LocalDate.ofInstant(start,ZoneOffset.UTC),day,"synthetic",j-1,LENGTH,open,Math.max(open,close),
                        Math.min(open,close),close,null,true,LENGTH));
            }
            var at=start.plusSeconds(60L*end);
            rsi.add(state.result(new Cut(at,at.plusSeconds(1)),null).stream()
                    .filter(v->v.definition().key().equals("rsi")).findFirst().orElseThrow().value());
        }
        var result=BasketMath.evaluate(new BasketMath.Policy(N,5,ZERO),BasketMath.Tier.B,inputs,null,
                price(p,first,N),price(p,end,N));
        assertThat(result.tier()).isEqualTo(BasketMath.Tier.B);
        var names=new HashMap<UUID,BasketMath.Name>();
        var exposure=new TreeMap<UUID,Double>();
        for(var n:result.companies()) {
            names.put(n.input().listing(),n);
            exposure.put(n.input().listing(),n.weight().multiply(price(p,first,N)).doubleValue());
        }
        var sector=new TreeMap<String,BigDecimal>();
        result.sectors().forEach((k,d)->{
            if(d.members()==d.available()) {
                sector.put(k+"/return",d.conditionalWeightedReturn());
                sector.put(k+"/breadth",d.breadth().net());
                sector.put(k+"/dispersion",d.sampleSd());
            }
        });
        var samples=new ArrayList<Dependence.Sample>();
        if(absent<0) for(int j=end-19;j<=end;j++) {
            var returns=new HashMap<UUID,Double>();
            for(int i=0;i<N;i++) returns.put(ids.get(i),p[j][i]/(double)p[j-1][i]-1);
            samples.add(new Dependence.Sample(start.plusSeconds(j*60L),"RAW",returns,p[j][N]/(double)p[j-1][N]-1));
        }
        var panel=Dependence.calculate(samples,exposure,groups,20,20,Duration.ofMinutes(1),"RAW");
        if(absent<0) assertThat(panel.psd()).isTrue();
        return new Measurement(minute,delay,absent<0?null:ids.get(absent).toString(),
                absent<0?ZERO:members.get(absent).position().fraction(),rsi,
                ids.stream().map(i->names.get(i).simple()).toList(),ids.stream().map(i->names.get(i).points()).toList(),
                sector,absent<0?result.basket().breadth().weightedNet():null,
                absent<0?result.basket().concentration().absolutePointHhi():null,
                panel.averageCompanyCorrelation(),panel.basketVariance());
    }
}
