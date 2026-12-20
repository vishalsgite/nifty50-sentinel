package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.market.MarketCalendar.Window;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.technical.Microstructure;
import com.zerored.sentinel.technical.TechnicalEngine;
import com.zerored.sentinel.technical.TechnicalInputs.*;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.forecast.ProspectiveEvidence.micros;

final class ProspectiveFeatures {
    static final String VERSION="SNT11AR-SYNTHETIC-1";
    static final List<String> MARKET=List.of("lag1","lag2","lag3","lag4","lag5","ew","elapsed","remaining");
    static final List<String> TECH=List.of("rsi","sma_distance","momentum","realized_variance","range_position","interval_volume");
    static final List<String> COLUMNS=java.util.stream.Stream.of(MARKET,
            List.of("rsi","sma_distance","momentum","realized_variance","range_position","interval_volume",
                    "quote.spread","quote.imbalance","indexLag","indexEw","peerReturn","peerBreadth","peerDispersion",
                    "relative","peerLag","weight","points","vsIndex")).flatMap(List::stream).toList();

    private ProspectiveFeatures() {}

    static Instant quoteAt(Instant start,int minute) {
        return minute==0?start:start.plusSeconds(60L*minute-2);
    }

    static void history(ObjectNode into,List<BigDecimal> six,int elapsed) {
        into.put("elapsed",elapsed).put("remaining",160-elapsed);
        if (six.stream().anyMatch(java.util.Objects::isNull)) return;
        var last=new ArrayList<Double>(5);
        for (int i=1;i<6;i++) last.add(simple(six.get(i),six.get(i-1)));
        double ew=last.getFirst();
        for (int i=1;i<5;i++) ew=.6*ew+.4*last.get(i);
        for (int i=1;i<=5;i++) into.put("lag"+i,last.get(5-i));
        into.put("ew",ew);
    }

    static double simple(BigDecimal to,BigDecimal from) {
        return to.divide(from,java.math.MathContext.DECIMAL128).subtract(BigDecimal.ONE).doubleValue();
    }

    static String technical(ObjectNode into,List<ProspectiveEvidence.Cash> prefix,Member m,UUID edition,Window s,
                            Instant measurement,String calendar) {
        if (prefix.stream().anyMatch(p->p==null || !p.known().isBefore(measurement))) return null;
        var series=new Series(m.companyId(),m.securityId(),m.primaryListing().id(),Interval.MINUTE,Source.SYNTHETIC_FIXTURE,
                Basis.CASH_RAW,edition.toString(),calendar);
        var state=new TechnicalEngine(Windows.defaults()).start(series);
        var inputs=new StringBuilder();
        var previous=prefix.getFirst();
        inputs.append(previous.observation().id());
        for (int j=1;j<prefix.size();j++) {
            var point=prefix.get(j);
            var end=s.from().plusSeconds(60L*j);
            var a=previous.observation();
            var b=point.observation();
            if (!a.delivery().stream().equals(b.delivery().stream()) || !a.rightsId().equals(b.rightsId())) return null;
            long volume=b.quote().cumulativeVolume()-a.quote().cumulativeVolume();
            double open=previous.price().doubleValue(), close=point.price().doubleValue();
            // The bar cannot be logically closed until both inputs are known and its interval has ended.
            Instant available=point.known().isAfter(previous.known())?point.known():previous.known();
            if (end.isAfter(available)) available=end;
            var lineage=a.id()+"/"+b.id();
            state.accept(new Bar(lineage,series,edition,end.minusSeconds(60),end,available,j,
                    LocalDate.ofInstant(s.from(),ZoneOffset.UTC),s.from().getEpochSecond(),"synthetic-160",
                    j-1,160,open,Math.max(open,close),Math.min(open,close),close,volume<0?null:volume,true,160));
            inputs.append('/').append(b.id());
            previous=point;
        }
        for (var cell:state.result(new Cut(measurement,measurement.plusNanos(1000)),null)) {
            var key=cell.definition().key();
            if (TECH.contains(key) && cell.value()!=null &&
                    (!Set.of("momentum","sma_distance").contains(key) || Integer.valueOf(20).equals(cell.window()))) {
                into.put(key,cell.value());
            }
        }
        return ForecastCatalog.digest(inputs.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static void book(ProspectiveEvidence.Cash anchor,Instant t,ObjectNode x,ObjectNode proof) {
        proof.putNull("bookRevision").putNull("bookPublished").putNull("bookExpiry").put("bookStatus","NO_ANCHOR");
        if (anchor==null) return;
        var view=Microstructure.inspect(new Microstructure.Visible(anchor.observation(),anchor.known()),null,
                new Cut(t,t),Duration.ofSeconds(5));
        var keys=Map.of("spread","quote.spread","imbalance_one","quote.imbalance");
        for (var metric:view.measures()) {
            String name=keys.get(metric.definition().key());
            if (name!=null && metric.value()!=null) x.put(name,metric.value());
        }
        proof.put("bookRevision",anchor.observation().id().toString()).put("bookPublished",micros(anchor.known()))
                .put("bookExpiry",micros(anchor.observation().retainUntil()))
                .put("bookStatus",x.has("quote.spread")&&x.has("quote.imbalance")?"READY":view.bookQuality());
    }

    static void peers(List<Member> roster,List<ObjectNode> features,List<BigDecimal> own) {
        var groups=new HashMap<String,List<Integer>>();
        for (int i=0;i<roster.size();i++) groups.computeIfAbsent(roster.get(i).sectorId(),k->new ArrayList<>()).add(i);
        for (int i=0;i<roster.size();i++) {
            int subject=i;
            var x=features.get(i);
            var peers=groups.get(roster.get(i).sectorId()).stream().filter(j -> j!=subject).toList();
            if (peers.size()>=2 && peers.stream().allMatch(j->own.get(j)!=null)) {
                var values=peers.stream().map(own::get).toList();
                double mean=values.stream().mapToDouble(BigDecimal::doubleValue).average().orElseThrow();
                double sum=values.stream().mapToDouble(v->Math.pow(v.doubleValue()-mean,2)).sum();
                x.put("peerReturn",mean).put("peerBreadth",values.stream().mapToInt(BigDecimal::signum).sum()/(double)values.size())
                        .put("peerDispersion",Math.sqrt(sum/(values.size()-1)));
                if (own.get(i)!=null) x.put("relative",own.get(i).doubleValue()-mean);
            }
            if (!peers.isEmpty() && peers.stream().allMatch(j->features.get(j).has("lag1"))) {
                x.put("peerLag",peers.stream().mapToDouble(j->features.get(j).path("lag1").asDouble()).average().orElseThrow());
            }
        }
    }
}
