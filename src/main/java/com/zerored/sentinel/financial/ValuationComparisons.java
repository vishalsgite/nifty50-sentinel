
package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.reference.ReferenceFormat;

import static com.zerored.sentinel.intelligence.Measures.PRECISION;

/** Deterministic comparison of already-qualified valuation evidence. */
public final class ValuationComparisons {
    private ValuationComparisons() {}

    public record Point(UUID issuer,String definition,String basis,BigDecimal multiple,Instant market,Instant known,
                        Instant retainUntil,String revision) {
        public Point {
            if (issuer==null||!ReferenceFormat.matches(definition,ReferenceFormat.LABEL)
                    ||!ReferenceFormat.matches(basis,ReferenceFormat.LABEL)||multiple==null||!ReferenceFormat.numeric(multiple)
                    ||!ReferenceFormat.instant(market)||!ReferenceFormat.instant(known)||!ReferenceFormat.instant(retainUntil)
                    || market.isAfter(known)||!retainUntil.isAfter(known)||!ReferenceFormat.matches(revision,ReferenceFormat.LABEL)) {
                throw new IllegalArgumentException("Invalid valuation comparison evidence");
            }
        }
    }

    public record Comparison(String version,BigDecimal value,Reason reason,List<String> evidence) {}

    public static Comparison percentile(Point subject,List<Point> history,Instant knownBefore,int minimum) {
        String version="valuation-midrank-v1";
        validate(history,knownBefore,minimum);
        // The subject can be computed at this cut. Earlier observations still require an exclusive witness.
        if (subject==null||subject.multiple().signum()<=0||subject.known().isAfter(knownBefore)
                ||!subject.retainUntil().isAfter(knownBefore)) return unavailable(version,Reason.UNQUALIFIED_SOURCE);
        var observations=new java.util.LinkedHashMap<Instant,Point>();
        for (var row:history) {
            if (row.issuer().equals(subject.issuer())&&row.market().isBefore(subject.market())
                    &&row.known().isBefore(subject.market()) && usable(row,knownBefore) && comparable(subject,row)) {
                if (observations.putIfAbsent(row.market(),row)!=null) return unavailable(version,Reason.INVALID_INPUT);
            }
        }
        if (observations.size()<minimum) return unavailable(version,Reason.WARMUP);
        long lower=observations.values().stream().filter(row->row.multiple().compareTo(subject.multiple())<0).count();
        long tied=observations.values().stream().filter(row->row.multiple().compareTo(subject.multiple())==0).count();
        var score=BigDecimal.valueOf(2*lower+tied).divide(BigDecimal.valueOf(2L*observations.size()),PRECISION);
        return new Comparison(version,score,null,observations.values().stream().map(Point::revision).sorted().toList());
    }

    public static Comparison relativeToPeers(Point subject,List<Point> peers,Instant knownBefore,int minimum) {
        String version="valuation-peer-median-v1";
        validate(peers,knownBefore,minimum);
        if (!usable(subject,knownBefore)) return unavailable(version,Reason.UNQUALIFIED_SOURCE);
        var issuers=new HashSet<UUID>();
        var eligible=new java.util.ArrayList<Point>();
        for(var row:peers) {
            if (!row.issuer().equals(subject.issuer())&&row.market().equals(subject.market())
                    &&usable(row,knownBefore)&&comparable(subject,row)) {
                if (!issuers.add(row.issuer())) return unavailable(version,Reason.INVALID_INPUT);
                eligible.add(row);
            }
        }
        if(eligible.size()<minimum) return unavailable(version,Reason.NO_PEERS);
        var values=eligible.stream().map(Point::multiple).sorted().toList();
        int middle=values.size()/2;
        var median=values.size()%2==0?values.get(middle-1).add(values.get(middle)).divide(BigDecimal.TWO):values.get(middle);
        return new Comparison(version,subject.multiple().divide(median,PRECISION),null,
                eligible.stream().map(Point::revision).sorted().toList());
    }

    private static void validate(List<Point> inputs,Instant knownBefore,int minimum) {
        if (minimum<1||minimum>4096||inputs.size()>4096||!ReferenceFormat.instant(knownBefore)) {
            throw new IllegalArgumentException("Invalid valuation comparison population");
        }
    }

    private static boolean usable(Point point,Instant knownBefore) {
        return point!=null&&point.multiple().signum()>0&&point.known().isBefore(knownBefore)
                &&point.retainUntil().isAfter(knownBefore);
    }

    private static boolean comparable(Point a,Point b) {
        return a.definition().equals(b.definition())&&a.basis().equals(b.basis());
    }

    private static Comparison unavailable(String version,Reason reason) {
        return new Comparison(version,null,reason,List.of());
    }
}
