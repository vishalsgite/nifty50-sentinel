package com.zerored.sentinel.history;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.CalendarReference;
import com.zerored.sentinel.reference.ReferenceFormat;

public final class History {
    public static final ZoneId EXCHANGE_ZONE = ZoneId.of("Asia/Kolkata");

    private History() {}

    public enum Interval {
        MINUTE("minute", 1), FIVE_MINUTES("5minute", 5), FIFTEEN_MINUTES("15minute", 15), DAILY("day", 0);

        private final String kiteName;
        private final int minutes;

        Interval(String kiteName, int minutes) {
            this.kiteName = kiteName;
            this.minutes = minutes;
        }

        public String kiteName() { return kiteName; }
        public boolean daily() { return minutes == 0; }
        public Duration duration() { return Duration.ofMinutes(minutes); }
    }

    public enum Basis { UNADJUSTED, PROVIDER_ADJUSTED, UNKNOWN }
    public enum Mode { FULL, INCREMENTAL, REPAIR, RECONCILE }
    public enum Disposition {
        COMPLETE, PARTIAL, EMPTY, CONFLICTING, PROVIDER_ERROR, UNAVAILABLE, RETENTION_EXPIRED,
        HOLIDAY, CLOSED, SUSPENDED, NOT_MEMBER, REFERENCE_UNAVAILABLE, UNMAPPED, CALENDAR_UNAVAILABLE
    }

    public record Values(BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, long volume) {
        public Values {
            if (!price(open) || !price(high) || !price(low) || !price(close) || volume < 0
                    || high.compareTo(open.max(close)) < 0 || low.compareTo(open.min(close)) > 0) {
                throw new IllegalArgumentException("Invalid OHLCV");
            }
        }

        private static boolean price(BigDecimal value) {
            return value != null && ReferenceFormat.numeric(value) && value.signum() > 0;
        }

        boolean numericallyEquals(Values other) {
            return volume == other.volume && open.compareTo(other.open) == 0 && high.compareTo(other.high) == 0
                    && low.compareTo(other.low) == 0 && close.compareTo(other.close) == 0;
        }
    }

    public record Candle(Instant sourceTime, String sourceTimestamp, Values values) {
        public Candle {
            if (!ReferenceFormat.instant(sourceTime) || sourceTimestamp == null || sourceTimestamp.length() > 45
                    || values == null) throw new IllegalArgumentException("Invalid candle");
        }
    }

    public record Instrument(UUID company, UUID issuer, UUID security, UUID listing, String isin, String symbol,
                             String token, UUID referenceEdition, CalendarReference calendar) {}

    public record Slot(Instant stamp, Instant from, Instant to) {}

    // One dated range is also the canonical checkpoint, independent of the caller's outer date range.
    public record Window(String provider, Basis basis, Interval interval, LocalDate date, UUID listing,
                         Instrument instrument, String calendarSha256, Instant requestFrom,
                         Instant requestTo, List<Slot> slots, List<Instant> partialStamps, Disposition excluded,
                         String reason, UUID refresh) {
        public Window {
            slots = List.copyOf(slots);
            partialStamps = List.copyOf(partialStamps);
        }
    }

    public record Plan(UUID id, Mode mode, LocalDate from, LocalDate toExclusive, Set<UUID> listings,
                       Set<Interval> intervals, Instant referenceKnownBefore, int priority, Instant notBefore) {
        public Plan(UUID id, Mode mode, LocalDate from, LocalDate toExclusive, Set<UUID> listings,
                    Set<Interval> intervals, Instant referenceKnownBefore, int priority) {
            this(id,mode,from,toExclusive,listings,intervals,referenceKnownBefore,priority,null);
        }
    }

    public record Batch(List<Candle> candles, int malformed, Instant publishedThrough, Long generation,
                        String sourceRevision, String responseSha256) {
        public Batch { candles = List.copyOf(candles); }
    }

    public record Accepted(Slot slot, Candle candle) {}
    public record Assessment(Disposition disposition, List<Accepted> accepted, List<Instant> missing,
                             List<Instant> conflicting, int duplicates, int rejected, int partial) {}

    public record Revision(UUID id, UUID predecessor, UUID security, UUID listing, UUID referenceEdition,
                           String calendarSha256, String provider, Basis basis, Interval interval,
                           LocalDate tradeDate, Instant bucketFrom, Instant bucketTo, Candle candle,
                           Instant sourcePublishedThrough, Instant acquiredAt, Instant knownAt, String sourceRevision,
                           String responseSha256, Long generation, Instrument instrument) {}
}
