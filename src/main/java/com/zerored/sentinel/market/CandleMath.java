package com.zerored.sentinel.market;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static com.zerored.sentinel.market.MarketData.*;

public final class CandleMath {
    private CandleMath() {}

    public record Bucket(int minutes, Instant from, Instant to) {}
    public record Candle(Bucket bucket, int openPaise, int highPaise, int lowPaise, int closePaise, Long exactVolume,
                         long withinWindowCounterIncrease, boolean counterDecreased, boolean ambiguousCounterClock,
                         boolean incompleteInterval, boolean intervalElapsed, int priceObservations, int snapshots,
                         SessionWindow session, List<UUID> inputs) {}

    private static final Comparator<Observation> LOCAL = Comparator
            .comparingLong((Observation o) -> o.delivery().stream().lease().processEpoch())
            .thenComparingLong(o -> o.delivery().stream().epoch()).thenComparingLong(o -> o.delivery().frame())
            .thenComparingInt(o -> o.delivery().packet());

    public static Bucket bucket(SessionWindow window, Instant source, int minutes) {
        if ((minutes != 1 && minutes != 5 && minutes != 15) || !window.continuous()
                || source == null || source.isBefore(window.from()) || !source.isBefore(window.to())) {
            throw new IllegalArgumentException("A verified continuous window and 1, 5 or 15 minute interval are required");
        }
        long offset = Duration.between(window.from(), source).toMinutes();
        Instant start = window.from().plus(Duration.ofMinutes(offset / minutes * minutes));
        return new Bucket(minutes, start, MarketRoster.earlier(start.plus(Duration.ofMinutes(minutes)), window.to()));
    }

    public static Candle reconstruct(Bucket bucket, SessionWindow window, List<Observation> input, Instant knownCut) {
        var snapshots = input.stream().filter(o -> window.equals(o.session()) && inside(o.quote().exchangeAt(), bucket))
                .sorted(Comparator.comparing((Observation o) -> o.quote().exchangeAt()).thenComparing(LOCAL)).toList();
        var prices = snapshots.stream().filter(o -> o.quote().lastPricePaise() != null && inside(o.quote().lastTradeAt(), bucket))
                .sorted(Comparator.comparing((Observation o) -> o.quote().lastTradeAt())
                        .thenComparing(o -> o.quote().exchangeAt()).thenComparing(LOCAL)).toList();
        if (prices.isEmpty()) return null;
        int high = prices.stream().mapToInt(o -> o.quote().lastPricePaise()).max().orElseThrow();
        int low = prices.stream().mapToInt(o -> o.quote().lastPricePaise()).min().orElseThrow();

        var counters = new ArrayList<Long>();
        boolean ambiguous = false;
        for (int i = 0; i < snapshots.size();) {
            var first = snapshots.get(i++).quote();
            long value = first.cumulativeVolume();
            boolean unique = true;
            while (i < snapshots.size() && first.exchangeAt().equals(snapshots.get(i).quote().exchangeAt())) {
                unique &= value == snapshots.get(i++).quote().cumulativeVolume();
            }
            ambiguous |= !unique;
            counters.add(unique ? value : null);
        }
        long increase = 0;
        boolean reset = false;
        for (int i = 1; i < counters.size(); i++) {
            Long before = counters.get(i-1), after = counters.get(i);
            if (before == null || after == null) continue;
            if (after < before) reset = true;
            else increase = Math.addExact(increase, after-before);
        }
        return new Candle(bucket, prices.getFirst().quote().lastPricePaise(), high, low,
                prices.getLast().quote().lastPricePaise(), null, increase, reset, ambiguous, true,
                !knownCut.isBefore(bucket.to()), prices.size(), snapshots.size(), window,
                snapshots.stream().map(Observation::id).toList());
    }

    private static boolean inside(Instant value, Bucket bucket) {
        return value != null && !value.isBefore(bucket.from()) && value.isBefore(bucket.to());
    }
}
