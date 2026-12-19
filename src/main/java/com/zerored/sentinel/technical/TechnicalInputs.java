package com.zerored.sentinel.technical;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.reference.ReferenceFormat;

public final class TechnicalInputs {
    private TechnicalInputs() {}

    public enum Basis { CASH_RAW, SPLIT_REBASED, UNQUALIFIED }
    public enum Source { HISTORICAL_PROXY, LIVE_SNAPSHOT_BAR, SYNTHETIC_FIXTURE }

    public record Series(UUID company, UUID security, UUID listing, Interval interval, Source source,
                         Basis basis, String basisEdition, String calendarEdition) {
        public Series {
            if (company == null || security == null || listing == null || interval == null || source == null || basis == null
                    || !ReferenceFormat.matches(basisEdition,ReferenceFormat.LABEL)
                    || !ReferenceFormat.matches(calendarEdition,ReferenceFormat.LABEL)) {
                throw new IllegalArgumentException("Series identity is incomplete");
            }
        }
    }

    public record Bar(String revision, Series series, UUID referenceEdition, Instant from, Instant to,
                      Instant available, long sequence, LocalDate date, long sessionNumber, String sessionShape,
                      int slot, int expectedSlots, double open, double high, double low, double close, Long volume,
                      boolean complete,int comparableSessionMinutes) {
        public Bar(String revision,Series series,UUID referenceEdition,Instant from,Instant to,Instant available,
                   long sequence,LocalDate date,long sessionNumber,String sessionShape,int slot,int expectedSlots,
                   double open,double high,double low,double close,Long volume,boolean complete) {
            this(revision,series,referenceEdition,from,to,available,sequence,date,sessionNumber,sessionShape,slot,
                    expectedSlots,open,high,low,close,volume,complete,0);
        }

        public Bar {
            if (!ReferenceFormat.matches(revision,"[A-Za-z0-9][A-Za-z0-9:._/-]{0,199}") || series == null || referenceEdition == null
                    || !ReferenceFormat.instant(from) || !ReferenceFormat.instant(to) || !from.isBefore(to)
                    || !ReferenceFormat.instant(available) || available.isBefore(to) || date == null
                    || !ReferenceFormat.matches(sessionShape,ReferenceFormat.LABEL) || slot < 0 || slot >= expectedSlots
                    || expectedSlots > 1440 || comparableSessionMinutes<0 || comparableSessionMinutes>1440 || !positive(open) || !positive(high) || !positive(low) || !positive(close)
                    || high < Math.max(open,close) || low > Math.min(open,close)
                    || (volume != null && volume < 0)) throw new IllegalArgumentException("Invalid technical bar");
        }
    }

    public record Cut(Instant market, Instant knowledge) {
        public Cut {
            if (!ReferenceFormat.instant(market) || !ReferenceFormat.instant(knowledge) || knowledge.isBefore(market)) {
                throw new IllegalArgumentException("Invalid calculation cut");
            }
        }

        public boolean admits(Bar bar) {
            return !bar.to().isAfter(market) && bar.available().isBefore(knowledge);
        }
    }

    public record Windows(java.util.List<Integer> averages, java.util.List<Integer> momentum, int rsi, int atr, int adx,
                          int fast, int slow, int signal, int bands, int volatility, int trailing, int opening,
                          int volumeSessions, int yangZhang, int minPairs, double benchmarkVarianceFloor,
                          java.util.List<Integer> dailyVolatility) {
        public Windows(java.util.List<Integer> averages, java.util.List<Integer> momentum, int rsi, int atr, int adx,
                       int fast, int slow, int signal, int bands, int volatility, int trailing, int opening,
                       int volumeSessions, int yangZhang, int minPairs, double benchmarkVarianceFloor) {
            this(averages,momentum,rsi,atr,adx,fast,slow,signal,bands,volatility,trailing,opening,
                    volumeSessions,yangZhang,minPairs,benchmarkVarianceFloor,java.util.List.of(5,10,20,30,60));
        }
        public Windows {
            averages = java.util.List.copyOf(averages);
            momentum = java.util.List.copyOf(momentum);
            dailyVolatility = java.util.List.copyOf(dailyVolatility);
            if (!valid(averages) || !valid(momentum) || !valid(dailyVolatility) || fast >= slow || !Double.isFinite(benchmarkVarianceFloor)
                    || benchmarkVarianceFloor <= 0 || volumeSessions > 64 || java.util.stream.IntStream.of(rsi,atr,adx,fast,slow,signal,bands,
                        volatility,trailing,opening,volumeSessions,yangZhang,minPairs).anyMatch(n -> n<2||n>512)) {
                throw new IllegalArgumentException("Invalid technical lookbacks");
            }
        }

        private static boolean valid(java.util.List<Integer> values) {
            return !values.isEmpty() && values.size() <= 16 && new java.util.HashSet<>(values).size() == values.size()
                    && values.stream().allMatch(n -> n >= 2 && n <= 512);
        }

        public static Windows defaults() {
            return new Windows(java.util.List.of(5,20,60),java.util.List.of(5,20,60),14,14,14,12,26,9,
                    20,20,20,15,20,20,20,1e-14);
        }
    }

    static boolean positive(double x) { return Double.isFinite(x) && x > 0; }
}
