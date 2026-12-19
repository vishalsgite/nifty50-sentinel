package com.zerored.sentinel.technical;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.zerored.sentinel.intelligence.Measures.Output;
import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.intelligence.Measures.Result;
import com.zerored.sentinel.market.MarketData.Depth;
import com.zerored.sentinel.market.MarketData.Observation;

import static com.zerored.sentinel.intelligence.Measures.Reason.*;
import static com.zerored.sentinel.technical.TechnicalMetric.*;

public final class Microstructure {
    private Microstructure() {}
    public record Visible(Observation observation,Instant durableAt) {}
    public record View(String observationId,String phase,String bookQuality,String clockQuality,List<Result> measures) {}
    private record Side(int count,long first,long total,long orders,Integer price,boolean valid) {}

    public static View inspect(Visible row,Visible previous,TechnicalInputs.Cut cut,Duration maxAge) {
        var out=new Output();
        if (row==null) return new View(null,"UNKNOWN","NO_OBSERVATION","UNKNOWN",missing());
        var observation=row.observation();
        var q=observation.quote();
        var session=observation.session();
        Instant source=q.exchangeAt()==null?null:q.exchangeAt().plusSeconds(1);
        boolean witnessed=row.durableAt().isBefore(cut.knowledge()) && !row.durableAt().isBefore(observation.receivedAt())
                && observation.receivedAt().isBefore(cut.knowledge()) && observation.retainUntil().isAfter(cut.knowledge());
        boolean continuous=session.continuous()&&session.from()!=null&&session.to()!=null
                && !cut.market().isBefore(session.from())&&cut.market().isBefore(session.to());
        boolean sourceClock=source!=null&&source.isBefore(cut.market())&&continuous
                &&!q.exchangeAt().isBefore(session.from())&&!source.isAfter(session.to());
        double age=sourceClock?seconds(source,cut.market()):Double.NaN;
        var bid=side(q.bids(),true);
        var ask=side(q.asks(),false);
        boolean twoSides=bid.count()>0&&ask.count()>0;
        boolean crossed=twoSides&&bid.price()>ask.price();
        boolean locked=twoSides&&bid.price().equals(ask.price());
        var sidesValid=bid.valid()&&ask.valid();
        Reason reason=!witnessed?UNQUALIFIED_SOURCE:!continuous?NON_CONTINUOUS:!sourceClock?INVALID_INPUT
                :age>maxAge.toNanos()/1e9?STALE:!sidesValid||crossed||locked?INVALID_INPUT:!twoSides?MISSING_INPUT:null;
        String quality=reason==null?(bid.count()==5&&ask.count()==5?"FULL":"SHALLOW")
                :reason==INVALID_INPUT&&sidesValid&&sourceClock&&crossed?"CROSSED"
                :reason==INVALID_INPUT&&sidesValid&&sourceClock&&locked?"LOCKED":reason.name();
        boolean safe=reason==null;
        double bp=safe?bid.price()/100.0:Double.NaN, ap=safe?ask.price()/100.0:Double.NaN;
        double mid=(bp+ap)/2, spread=ap-bp;
        double weight=safe?ask.first()/((double)bid.first()+ask.first()):Double.NaN;
        double weighted=ap+(bp-ap)*weight;
        put(out,BID,bp,reason); put(out,ASK,ap,reason); put(out,MIDPOINT,mid,reason); put(out,SPREAD,spread,reason);
        put(out,SPREAD_BPS,spread*10_000/mid,reason);
        put(out,SPREAD_FRACTION,spread/mid,reason);
        out.add(DISPLAYED_BID_SHARES.definition,null,safe?BigDecimal.valueOf(bid.total()):null,reason);
        out.add(DISPLAYED_ASK_SHARES.definition,null,safe?BigDecimal.valueOf(ask.total()):null,reason);
        out.add(DISPLAYED_BID_ORDERS.definition,null,safe?BigDecimal.valueOf(bid.orders()):null,reason);
        out.add(DISPLAYED_ASK_ORDERS.definition,null,safe?BigDecimal.valueOf(ask.orders()):null,reason);
        put(out,BID_LEVELS,bid.valid()&&witnessed?bid.count():Double.NaN,INVALID_INPUT);
        put(out,ASK_LEVELS,ask.valid()&&witnessed?ask.count():Double.NaN,INVALID_INPUT);
        put(out,IMBALANCE_ONE,safe?imbalance(bid.first(),ask.first()):Double.NaN,reason);
        put(out,IMBALANCE_FIVE,safe&&bid.count()==5&&ask.count()==5?imbalance(bid.total(),ask.total()):Double.NaN,reason);
        put(out,IMBALANCE_TOTAL,safe?imbalance(q.aggregateBuyQuantity(),q.aggregateSellQuantity()):Double.NaN,reason==null?INVALID_DENOMINATOR:reason);
        put(out,WEIGHTED_MIDPOINT,weighted,reason); put(out,MIDPOINT_DISPLACEMENT,(weighted-mid)/mid,reason);
        put(out,MICROPRICE_DIFFERENCE,weighted-mid,reason);
        put(out,BOOK_AGE,witnessed?age:Double.NaN,reason); put(out,OBSERVATION_AGE,witnessed?age:Double.NaN,reason);
        put(out,PROCESSING_DELAY,witnessed?seconds(observation.receivedAt(),row.durableAt()):Double.NaN,UNQUALIFIED_SOURCE);
        put(out,TIME_FROM_OPEN,continuous&&witnessed?seconds(session.from(),cut.market()):Double.NaN,NON_CONTINUOUS);
        put(out,TIME_TO_END,continuous&&witnessed?seconds(cut.market(),session.to()):Double.NaN,NON_CONTINUOUS);

        boolean eligibleObservation=witnessed&&continuous&&sourceClock&&age<=maxAge.toNanos()/1e9;
        var tradeUpper=q.lastTradeAt()==null?null:q.lastTradeAt().plusSeconds(1);
        boolean tradeClock=continuous&&tradeUpper!=null&&tradeUpper.isBefore(cut.market())
                && !q.lastTradeAt().isBefore(session.from())&&sourceClock&&!tradeUpper.isAfter(source);
        double tradeAge=witnessed&&tradeClock?seconds(tradeUpper,cut.market()):Double.NaN;
        var tradeFailure=!witnessed?UNQUALIFIED_SOURCE:!continuous?NON_CONTINUOUS
                :!sourceClock?INVALID_INPUT:!eligibleObservation?STALE:tradeUpper==null?MISSING_INPUT
                :!tradeClock?INVALID_INPUT:tradeAge>maxAge.toNanos()/1e9?STALE:null;
        boolean eligibleTrade=tradeFailure==null;
        put(out,LAST_TRADE_AGE,tradeAge,tradeFailure);
        double atp=eligibleObservation&&q.averagePricePaise()!=null&&q.averagePricePaise()>0&&q.cumulativeVolume()>0
                ?q.averagePricePaise()/100.0:Double.NaN;
        double price=eligibleTrade&&q.lastPricePaise()!=null&&q.lastPricePaise()>0?q.lastPricePaise()/100.0:Double.NaN;
        put(out,PROVIDER_AVERAGE,atp,eligibleObservation?MISSING_INPUT:reason);
        put(out,PROVIDER_AVERAGE_DISTANCE,price/atp-1,eligibleTrade?MISSING_INPUT:tradeFailure);
        out.add(CUMULATIVE_VOLUME_DELTA.definition,null,eligibleObservation?delta(row,previous,cut.knowledge()):null,INCOMPLETE_WINDOW);
        return new View(observation.id().toString(),witnessed?session.phase().name():"UNKNOWN",quality,
                sourceClock&&witnessed?"SOURCE_SECOND_UPPER_BOUND":"UNQUALIFIED",out.list());
    }

    private static BigDecimal delta(Visible now,Visible previous,Instant knowledge) {
        if (previous==null||!previous.durableAt().isBefore(now.durableAt())) return null;
        var a=now.observation(); var b=previous.observation();
        if (previous.durableAt().isBefore(b.receivedAt()) || !b.retainUntil().isAfter(knowledge)
                || b.quote().exchangeAt()==null || b.quote().exchangeAt().isBefore(a.session().from())) return null;
        if (!a.delivery().stream().equals(b.delivery().stream()) || !a.session().equals(b.session())
                ||!a.instrument().equals(b.instrument()) || !a.referenceEdition().equals(b.referenceEdition())
                ||a.delivery().frame()-b.delivery().frame()!=1
                ||a.quote().exchangeAt()==null
                ||a.quote().exchangeAt().isBefore(b.quote().exchangeAt())
                ||a.quote().cumulativeVolume()<b.quote().cumulativeVolume() || b.quote().cumulativeVolume()<0) return null;
        return BigDecimal.valueOf(a.quote().cumulativeVolume()-b.quote().cumulativeVolume());
    }

    private static Side side(List<Depth> levels,boolean bids) {
        if (levels.size()!=5) return new Side(0,0,0,0,null,false);
        int count=0,previous=0;
        long sum=0,first=0,orders=0;
        Integer price=null;
        boolean empty=false;
        for (var level:levels) {
            if (level.displayedQuantity()==0&&level.displayedOrders()==0&&level.pricePaise()==null) {empty=true;continue;}
            if (empty||level.pricePaise()==null||level.pricePaise()<=0||level.displayedQuantity()<=0||level.displayedOrders()<=0
                    ||(count>0&&(bids?level.pricePaise()>=previous:level.pricePaise()<=previous))) {
                return new Side(count,first,sum,orders,price,false);
            }
            if (count++==0) {first=level.displayedQuantity();price=level.pricePaise();}
            previous=level.pricePaise();
            orders+=level.displayedOrders();
            try {sum=Math.addExact(sum,level.displayedQuantity());}
            catch (ArithmeticException overflow) {return new Side(count,first,sum,orders,price,false); }
        }
        return new Side(count,first,sum,orders,price,true);
    }

    private static double imbalance(long a,long b) {
        return a<0||b<0||a==0&&b==0?Double.NaN:((double)a-b)/((double)a+b);
    }
    private static double seconds(Instant a,Instant b) { return Duration.between(a,b).toNanos()/1e9; }
    private static void put(Output out,TechnicalMetric metric,double value,Reason failure) {
        out.add(metric.definition,null,value,failure==null?MISSING_INPUT:failure);
    }

    private static List<Result> missing() {
        var out=new Output();
        for (var metric:List.of(BID,ASK,MIDPOINT,SPREAD,SPREAD_BPS,BID_LEVELS,ASK_LEVELS,IMBALANCE_ONE,IMBALANCE_FIVE,
                IMBALANCE_TOTAL,WEIGHTED_MIDPOINT,MIDPOINT_DISPLACEMENT,BOOK_AGE,OBSERVATION_AGE,PROCESSING_DELAY,
                SPREAD_FRACTION,DISPLAYED_BID_SHARES,DISPLAYED_ASK_SHARES,DISPLAYED_BID_ORDERS,DISPLAYED_ASK_ORDERS,
                MICROPRICE_DIFFERENCE,LAST_TRADE_AGE,
                TIME_FROM_OPEN,TIME_TO_END,PROVIDER_AVERAGE,PROVIDER_AVERAGE_DISTANCE,CUMULATIVE_VOLUME_DELTA)) {
            put(out,metric,Double.NaN,MISSING_INPUT);
        }
        return out.list();
    }
}
