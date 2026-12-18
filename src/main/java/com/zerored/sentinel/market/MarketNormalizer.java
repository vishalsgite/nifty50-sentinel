package com.zerored.sentinel.market;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceFormat;
import tools.jackson.databind.json.JsonMapper;

import static com.zerored.sentinel.market.MarketData.*;

public final class MarketNormalizer {
    public record Admission(Stream stream, MarketRoster roster, Set<Long> dispatched, Instant usableUntil,
                            String rightsId, Instant rightsUntil, Duration retention, boolean allowUnclassified) {
        public Admission { dispatched = Set.copyOf(dispatched); }
    }
    public record Frame(Admission admission, long sequence, Instant receivedAt, long ingressNanos, byte[] bytes) {}

    private final KiteCashDecoder decoder;
    private final MarketCalendar calendar;
    private final Duration futureClockAllowance;
    private final JsonMapper json = ReferenceFormat.mapper();

    public MarketNormalizer(KiteCashDecoder decoder, MarketCalendar calendar, Duration futureClockAllowance) {
        this.decoder = decoder;
        this.calendar = calendar;
        this.futureClockAllowance = futureClockAllowance;
    }

    public List<Receipt> normalize(Frame frame) {
        long started = System.nanoTime();
        var parsed = decoder.decode(frame.bytes());
        if (parsed.heartbeat()) return List.of();
        if (parsed.rejection() != null) return List.of(receipt(frame, -1, null, parsed.rejection(), started));
        var packets = parsed.packets();
        var result = new ArrayList<Receipt>(packets.size());
        for (int i = 0; i < packets.size(); i++) {
            var packet = packets.get(i);
            result.add(packet.rejection() == null ? quote(frame, i, packet.quote(), started)
                    : receipt(frame, i, null, packet.rejection(), started));
        }
        return List.copyOf(result);
    }

    private Receipt quote(Frame frame, int ordinal, Quote quote, long started) {
        var admission = frame.admission();
        var roster = admission.roster();
        Instant received = frame.receivedAt();
        if (!roster.validAt(received) || !received.isBefore(admission.usableUntil())
                || !received.isBefore(admission.rightsUntil())) return receipt(frame, ordinal, null, Reason.FENCED, started);
        var binding = roster.authorized().get(quote.token());
        if (binding == null) return receipt(frame, ordinal, null, Reason.UNKNOWN_TOKEN, started);
        if (!admission.dispatched().contains(quote.token())) return receipt(frame, ordinal, null, Reason.NOT_DISPATCHED, started);

        Instant ex = quote.exchangeAt(), trade = quote.lastTradeAt();
        if (ex != null && ex.isBefore(roster.effectiveFrom())) {
            return receipt(frame, ordinal, null, Reason.OUTSIDE_EFFECTIVE_INTERVAL, started);
        }
        if (ex != null && ex.isAfter(received.plus(futureClockAllowance))
                || trade != null && (trade.isAfter(received.plus(futureClockAllowance)) || ex != null && trade.isAfter(ex))) {
            return receipt(frame, ordinal, null, Reason.SOURCE_CLOCK, started);
        }
        var phase = calendar.classify(roster, ex, received);
        if (phase.phase() == Phase.UNKNOWN && !admission.allowUnclassified()) {
            return receipt(frame, ordinal, null, Reason.OUTSIDE_EFFECTIVE_INTERVAL, started);
        }
        Instant retainUntil = MarketRoster.earlier(received.plus(admission.retention()), admission.rightsUntil());
        var coordinate = new Coordinate(admission.stream(), frame.sequence(), ordinal);
        var observation = new Observation(1, id(coordinate), roster.indexId(), roster.scope(), "KITE", coordinate,
                binding, roster.edition(), roster.sha256(), admission.rightsId(), received, retainUntil, quote, phase,
                digest(json.writeValueAsBytes(quote)));
        return receipt(frame, ordinal, observation, null, started);
    }

    private static Receipt receipt(Frame frame, int ordinal, Observation observation, Reason reason, long started) {
        var coordinate = new Coordinate(frame.admission().stream(), frame.sequence(), ordinal);
        return new Receipt(observation == null ? id(coordinate) : observation.id(), coordinate,
                frame.receivedAt().truncatedTo(ChronoUnit.MICROS), observation, reason, frame.ingressNanos(), started, System.nanoTime());
    }

    private static UUID id(Coordinate c) {
        var stream = c.stream();
        var lease = stream.lease();
        String data = lease.scope() + "/" + lease.owner() + "/" + lease.processEpoch() + "/" + stream.epoch()
                + "/" + c.frame() + "/" + c.packet();
        return UUID.nameUUIDFromBytes(data.getBytes(StandardCharsets.US_ASCII));
    }

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
