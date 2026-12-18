package com.zerored.sentinel.market;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.Scope;

public final class MarketData {
    private MarketData() {}

    /** Prices use integer paise. Zero is the vendor's absent price sentinel. Counts use unsigned wire widths. */
    public record Depth(long displayedQuantity, Integer pricePaise, int displayedOrders) {}
    public record Quote(long token, Integer lastPricePaise, long lastTradeQuantity, Integer averagePricePaise,
                        long cumulativeVolume, long aggregateBuyQuantity, long aggregateSellQuantity,
                        Integer reportedOpenPaise, Integer reportedHighPaise, Integer reportedLowPaise,
                        Integer reportedClosePaise, Instant lastTradeAt, Instant exchangeAt,
                        List<Depth> bids, List<Depth> asks) {
        public Quote {
            bids = List.copyOf(bids);
            asks = List.copyOf(asks);
        }
    }

    public enum Reason {
        FRAME_SIZE, FRAME_LAYOUT, PACKET_MODE, NON_CASH_PACKET, INVALID_FIELDS, UNKNOWN_TOKEN,
        NOT_DISPATCHED, OUTSIDE_EFFECTIVE_INTERVAL, SOURCE_CLOCK, FENCED, QUEUE_OVERFLOW, TRANSPORT_GAP,
        ADJACENT_SNAPSHOT, EXPIRED_RIGHTS, PUBLISH_RECORD_REJECTED
    }

    public enum Phase { PRE_OPEN, CONTINUOUS, SPECIAL_CONTINUOUS, CLOSING_AUCTION, CLOSED, HOLIDAY, UNKNOWN }

    public record SessionWindow(Phase phase, Instant from, Instant to, String calendarId, String calendarVersion,
                                String evidence) {
        public boolean continuous() {
            return phase == Phase.CONTINUOUS || phase == Phase.SPECIAL_CONTINUOUS;
        }
    }

    public record Binding(long token, UUID companyId, UUID issuerId, UUID securityId, UUID listingId,
                          String isin, String symbol, String sectorId, BigDecimal qualifiedWeight) {}
    public record Lease(Scope scope, UUID owner, long processEpoch) {}
    public record Stream(Lease lease, long epoch, long generation, UUID sessionId) {}
    public record Coordinate(Stream stream, long frame, int packet) {}

    public record Observation(int schemaVersion, UUID id, String indexId, Scope scope, String provider,
                              Coordinate delivery, Binding instrument, UUID referenceEdition, String referenceSha256,
                              String rightsId, Instant receivedAt, Instant retainUntil, Quote quote,
                              SessionWindow session, String fingerprint) {}

    public record Event(int schemaVersion, Observation observation, Instant sqlDurabilityObservedAt) {}
    public enum Disposition { ACCEPTED, DUPLICATE, REJECTED }

    public record Receipt(UUID id, Coordinate delivery, Instant receivedAt, Observation observation, Reason reason,
                          long ingressNanos, long normalizationStartNanos, long decodedNanos) {}
    public record Result(Receipt receipt, Disposition disposition, UUID observationId, Reason reason) {}
}
