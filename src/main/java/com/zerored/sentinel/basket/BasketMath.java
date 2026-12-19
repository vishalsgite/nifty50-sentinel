package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

import static java.math.BigDecimal.*;
import static java.math.MathContext.DECIMAL128;

/** Observed price-index attribution within one qualified constant-methodology segment. */
public final class BasketMath {
    private BasketMath() {}
    public static final String VERSION="SNT07-1.1";
    public enum Tier { A, B, C, D }
    public enum Crossing { NONE, ORDINARY_DIVIDEND, SPLIT, BONUS, SPECIAL_DIVIDEND, UNRESOLVED, REBALANCE, HALT, SESSION, DIVISOR }
    public record Policy(int size,int topK,BigDecimal flat) {
        public Policy {
            if (size<2 || size>50 || topK<1 || topK>size || flat==null || flat.signum()<0 || flat.compareTo(ONE)>=0)
                throw new IllegalArgumentException("Invalid basket policy");
        }
    }
    public record Input(UUID listing,String sector,BigDecimal start,BigDecimal end,BigDecimal shares,BigDecimal iwf,
                        BigDecimal factor,BigDecimal weight,BigDecimal referencePrice,Crossing crossing,
                        BigDecimal newPerOld,BigDecimal volume,BigDecimal rvol) {
        BigDecimal quantity() {
            return positive(shares)&&positive(iwf)&&iwf.compareTo(ONE)<=0&&positive(factor)
                    ?shares.multiply(iwf).multiply(factor):null;
        }
        BigDecimal comparable() {
            if (!positive(end)) return null;
            return switch (crossing) {
                case NONE,ORDINARY_DIVIDEND -> end;
                case SPLIT,BONUS -> positive(newPerOld)?end.multiply(newPerOld):null;
                default -> null;
            };
        }
    }
    public record Name(Input input,String status,BigDecimal change,BigDecimal simple,BigDecimal percent,
                       BigDecimal weight,BigDecimal points,BigDecimal vsIndex,BigDecimal vsSector,
                       Integer returnRank,Integer sectorRank,Integer signedPointRank) {}
    public record Result(Tier tier,String status,BigDecimal observedStart,BigDecimal observedEnd,
                         BigDecimal reconstructedStart,BigDecimal reconstructedEnd,BigDecimal levelErrorStart,
                         BigDecimal levelErrorEnd,BigDecimal intervalResidual,List<Name> companies,
                         Distribution basket,Map<String,Distribution> sectors,List<String> leadership) {}
    public record Breadth(int up,int down,int flat,int missing,BigDecimal advanceDecline,BigDecimal net,
                          BigDecimal conditionalNet,BigDecimal upWeight,BigDecimal downWeight,BigDecimal flatWeight,
                          BigDecimal missingWeight,BigDecimal weightedNet,BigDecimal divergence) {}
    public record Concentration(BigDecimal weightHhi,BigDecimal absolutePointHhi,BigDecimal largestAbsoluteShare,
                                BigDecimal heavyWeight,int heavyAvailable,BigDecimal heavySignedPressure,
                                BigDecimal heavyAbsolutePressure,BigDecimal winners,BigDecimal losers,
                                UUID firstPositive,UUID firstNegative) {}
    public record Distribution(int members,int available,BigDecimal originalWeight,BigDecimal coveredWeight,
                               BigDecimal weightedSum,BigDecimal conditionalWeightedReturn,BigDecimal equalReturn,
                               BigDecimal points,BigDecimal relative,BigDecimal sampleSd,BigDecimal conditionalWeightedSd,
                               BigDecimal range,BigDecimal median,BigDecimal iqr,Breadth breadth,Concentration concentration,
                               int volumeCount,BigDecimal volume,int rvolCount,int aboveNormalVolume) {}

    public static Result evaluate(Policy policy,Tier requested,List<Input> inputs,BigDecimal divisor,
                                  BigDecimal observedStart,BigDecimal observedEnd) {
        if (inputs.size()!=policy.size || requested==null || inputs.stream().map(Input::listing).distinct().count()!=inputs.size()
                || inputs.stream().anyMatch(i->i.listing==null||i.sector==null||i.sector.isBlank()||i.crossing==null
                ||i.volume!=null&&i.volume.signum()<0||i.rvol!=null&&i.rvol.signum()<0))
            throw new IllegalArgumentException("Incomplete or incompatible effective population");
        var rows=inputs.stream().sorted(Comparator.comparing(Input::listing)).toList();
        boolean exact=requested==Tier.A&&positive(divisor)&&rows.stream().allMatch(i->i.quantity()!=null);
        boolean vector=(requested==Tier.B||requested==Tier.C)&&rows.stream().allMatch(i->positive(i.weight))
                &&sum(rows,Input::weight).compareTo(ONE)==0;
        boolean project=requested==Tier.B&&rows.stream().anyMatch(i->i.referencePrice!=null);
        boolean fullStart=rows.stream().allMatch(i->positive(i.start));
        if (project&&(!fullStart||!rows.stream().allMatch(i->positive(i.referencePrice)))) vector=false;
        var tier=exact||vector?requested:Tier.D;
        boolean complete=fullStart&&rows.stream().allMatch(i->i.comparable()!=null);
        var cap=exact&&fullStart?sum(rows,i->i.quantity().multiply(i.start)):null;
        var start=divide(cap,divisor);
        var end=exact&&complete?divide(sum(rows,i->i.quantity().multiply(i.comparable())),divisor):null;
        var scale=vector&&project?sum(rows,BasketMath::floating):null;
        var indexReturn=positive(observedStart)&&positive(observedEnd)?ret(observedEnd,observedStart):null;
        var names=new ArrayList<Name>();
        for (var i:rows) {
            var w=switch(tier) {
                case A -> cap==null?null:divide(i.quantity().multiply(i.start),cap);
                case B -> project?divide(floating(i),scale):i.weight;
                case C -> i.weight;
                case D -> null;
            };
            var status=!positive(i.start)?"MISSING_START":!positive(i.end)?"MISSING_END":
                    i.comparable()==null?"UNSUPPORTED_"+i.crossing:"AVAILABLE";
            var change="AVAILABLE".equals(status)?i.comparable().subtract(i.start):null;
            var r=divide(change,i.start);
            var points=exact&&change!=null?divide(i.quantity().multiply(change),divisor):
                    vector&&positive(observedStart)&&r!=null?observedStart.multiply(w).multiply(r):null;
            names.add(new Name(i,status,change,r,r==null?null:r.movePointRight(2),w,points,minus(r,indexReturn),null,null,null,null));
        }
        var all=distribution(names,policy,indexReturn);
        var groups=new TreeMap<String,List<Name>>();
        names.forEach(n->groups.computeIfAbsent(n.input.sector,k->new ArrayList<>()).add(n));
        var sectors=new TreeMap<String,Distribution>();
        groups.forEach((key,list)->sectors.put(key,distribution(list,policy,indexReturn)));
        var leaders=sectors.keySet().stream().filter(k->sectors.get(k).conditionalWeightedReturn!=null)
                .sorted(Comparator.comparing((String k)->sectors.get(k).conditionalWeightedReturn).reversed()
                        .thenComparing(Function.identity())).toList();
        var ranked=names.stream().map(n->{
            var group=groups.get(n.input.sector);
            var sector=sectors.get(n.input.sector);
            var peer=sector.conditionalWeightedReturn!=null?sector.conditionalWeightedReturn:sector.equalReturn;
            return new Name(n.input,n.status,n.change,n.simple,n.percent,n.weight,n.points,n.vsIndex,minus(n.simple,peer),
                    rank(names,n,false),rank(group,n,false),rank(names,n,true));
        }).toList();
        var residual=complete&&indexReturn!=null?minus(observedEnd.subtract(observedStart),all.points):null;
        if (complete&&exact&&end.subtract(start).subtract(all.points).abs().compareTo(
                new BigDecimal("1e-8").max(all.points.abs().scaleByPowerOfTen(-10)))>0)
            throw new ArithmeticException("Point conservation failed");
        if (all.points!=null&&sum(new ArrayList<>(sectors.values()),Distribution::points).compareTo(all.points)!=0)
            throw new ArithmeticException("Sector reconciliation failed");
        return new Result(tier,!complete?"PARTIAL":tier==Tier.D?"UNWEIGHTED":indexReturn==null?"NO_BENCHMARK":
                switch(tier){case A->"EXACT";case B->"WEIGHT_ESTIMATE";default->"LAGGED_PROXY";},
                observedStart,observedEnd,start,end,minus(observedStart,start),minus(observedEnd,end),residual,
                ranked,all,Collections.unmodifiableMap(sectors),leaders);
    }

    private static Integer rank(List<Name> rows,Name n,boolean signed) {
        var value=signed?n.points:n.simple;
        if (value==null||signed&&value.signum()==0) return null;
        return 1+(int)rows.stream().filter(x->{
            var other=signed?x.points:x.simple;
            if (other==null||signed&&other.signum()!=value.signum()) return false;
            int cmp=(signed?other.abs():other).compareTo(signed?value.abs():value);
            return cmp>0||cmp==0&&x.input.listing.compareTo(n.input.listing)<0;
        }).count();
    }
    private static Distribution distribution(List<Name> rows,Policy p,BigDecimal indexReturn) {
        var valid=rows.stream().filter(n->n.simple!=null).sorted(Comparator.comparing(Name::simple)).toList();
        int size=valid.size();
        boolean weighted=rows.stream().allMatch(n->n.weight!=null);
        var original=weighted?sum(rows,Name::weight):null;
        var covered=weighted?sum(valid,Name::weight):null;
        var ew=divide(sum(valid,Name::simple),valueOf(size));
        var wr=weighted&&size>0?sum(valid,n->n.weight.multiply(n.simple)):null;
        var mean=divide(wr,covered);
        var sd=size<2?null:divide(sum(valid,n->n.simple.subtract(ew).pow(2)),valueOf(size-1)).sqrt(DECIMAL128);
        var wsd=size<2||mean==null?null:divide(sum(valid,n->n.simple.subtract(mean).pow(2).multiply(n.weight)),covered).sqrt(DECIMAL128);
        var up=valid.stream().filter(n->n.simple.compareTo(p.flat)>0).toList();
        var down=valid.stream().filter(n->n.simple.compareTo(p.flat.negate())<0).toList();
        var uw=weighted?sum(up,Name::weight):null;
        var dw=weighted?sum(down,Name::weight):null;
        var diff=valueOf(up.size()-down.size());
        var net=divide(diff,valueOf(rows.size()));
        var wn=minus(uw,dw);
        var breadth=new Breadth(up.size(),down.size(),size-up.size()-down.size(),rows.size()-size,
                divide(valueOf(up.size()),valueOf(down.size())),net,divide(diff,valueOf(size)),uw,dw,
                weighted?covered.subtract(uw).subtract(dw):null,minus(original,covered),wn,minus(divide(wn,original),net));
        var points=valid.stream().filter(n->n.points!=null).sorted(Comparator.comparing(Name::points)).toList();
        var gross=sum(points,n->n.points.abs());
        var heavy=weighted?rows.stream().sorted(Comparator.comparing(Name::weight).reversed()
                .thenComparing(n->n.input.listing)).limit(p.topK).toList():List.<Name>of();
        var active=heavy.stream().filter(n->n.simple!=null).toList();
        var concentration=new Concentration(weighted?sum(rows,n->n.weight.pow(2)):null,
                divide(sum(points,n->n.points.pow(2)),gross.pow(2)),
                divide(points.stream().map(n->n.points.abs()).max(BigDecimal::compareTo).orElse(null),gross),
                weighted?sum(heavy,Name::weight):null,active.size(),
                active.isEmpty()?null:sum(active,n->n.weight.multiply(n.simple)),
                active.isEmpty()?null:sum(active,n->n.weight.multiply(n.simple.abs())),
                points.isEmpty()?null:sum(points,n->n.points.max(ZERO)),points.isEmpty()?null:sum(points,n->n.points.min(ZERO)),
                points.isEmpty()||points.getLast().points.signum()<=0?null:points.getLast().input.listing,
                points.isEmpty()||points.getFirst().points.signum()>=0?null:points.getFirst().input.listing);
        var volumes=valid.stream().filter(n->n.input.volume!=null).toList();
        var relative=valid.stream().filter(n->n.input.rvol!=null).toList();
        return new Distribution(rows.size(),size,original,covered,wr,mean,ew,points.isEmpty()?null:sum(points,Name::points),
                minus(weighted?mean:ew,indexReturn),sd,wsd,size<2?null:valid.getLast().simple.subtract(valid.getFirst().simple),
                quantile(valid,2),size<2?null:quantile(valid,3).subtract(quantile(valid,1)),breadth,concentration,
                volumes.size(),volumes.isEmpty()?null:sum(volumes,n->n.input.volume),relative.size(),
                (int)relative.stream().filter(n->n.input.rvol.compareTo(ONE)>0).count());
    }
    private static BigDecimal quantile(List<Name> rows,int quarter) {
        if (rows.isEmpty()) return null;
        int k=(rows.size()-1)*quarter;
        var lo=rows.get(k/4).simple;
        return lo.add(rows.get((k+3)/4).simple.subtract(lo).multiply(valueOf(k%4)).divide(valueOf(4)));
    }
    private static BigDecimal floating(Input i) { return divide(i.weight.multiply(i.start),i.referencePrice); }
    private static BigDecimal ret(BigDecimal u,BigDecimal t) { return divide(u.subtract(t),t); }
    private static boolean positive(BigDecimal x) { return x!=null&&x.signum()>0; }
    private static BigDecimal divide(BigDecimal x,BigDecimal y) { return x==null||!positive(y)?null:x.divide(y,DECIMAL128); }
    private static BigDecimal minus(BigDecimal x,BigDecimal y) { return x==null||y==null?null:x.subtract(y); }
    private static <T> BigDecimal sum(List<T> rows,Function<T,BigDecimal> f) {
        return rows.stream().map(f).filter(Objects::nonNull).reduce(ZERO,BigDecimal::add);
    }
}
