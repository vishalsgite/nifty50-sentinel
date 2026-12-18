package com.zerored.sentinel.market;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static com.zerored.sentinel.market.MarketData.*;

/** Kite binary message parser. Structural failure invalidates the complete message. */
public final class KiteCashDecoder {
    public static final int FULL_BYTES = 184;
    private static final int NSE_CASH = 1;

    public record Packet(Quote quote, Reason rejection) {}
    public record Parsed(boolean heartbeat, Reason rejection, List<Packet> packets) {}

    private final int maxBytes;
    private final int maxPackets;

    public KiteCashDecoder(int maxBytes, int maxPackets) {
        this.maxBytes = maxBytes;
        this.maxPackets = maxPackets;
    }

    public Parsed decode(byte[] frame) {
        if (frame.length == 1) return new Parsed(true, null, List.of());
        if (frame.length < 2 || frame.length > maxBytes) return invalid(Reason.FRAME_SIZE);
        var data = ByteBuffer.wrap(frame);
        int count = Short.toUnsignedInt(data.getShort());
        if (count == 0 || count > maxPackets) return invalid(Reason.FRAME_LAYOUT);

        var packets = new ArrayList<Packet>(count);
        for (int i = 0; i < count; i++) {
            if (data.remaining() < Short.BYTES) return invalid(Reason.FRAME_LAYOUT);
            int size = Short.toUnsignedInt(data.getShort());
            if (size == 0 || data.remaining() < size) return invalid(Reason.FRAME_LAYOUT);
            int start = data.position();
            packets.add(size == FULL_BYTES ? full(data.slice(start, size)) : new Packet(null, Reason.PACKET_MODE));
            data.position(start + size);
        }
        return data.hasRemaining() ? invalid(Reason.FRAME_LAYOUT) : new Parsed(false, null, List.copyOf(packets));
    }

    public static boolean nseCash(long token) {
        return token > 0 && token <= 0xffffffffL && (token & 0xffL) == NSE_CASH;
    }

    private static Parsed invalid(Reason reason) {
        return new Parsed(false, reason, List.of());
    }

    private static Packet full(ByteBuffer b) {
        long token = unsigned(b);
        if (!nseCash(token)) return new Packet(null, Reason.NON_CASH_PACKET);
        try {
            Integer price = price(b.getInt());
            long quantity = unsigned(b);
            Integer average = price(b.getInt());
            long volume = unsigned(b), buy = unsigned(b), sell = unsigned(b);
            Integer open = price(b.getInt()), high = price(b.getInt()), low = price(b.getInt()), close = price(b.getInt());
            Instant traded = timestamp(unsigned(b));
            b.position(60); // The three open-interest integers have no cash-equity meaning.
            Instant exchange = timestamp(unsigned(b));
            var bids = depth(b);
            var asks = depth(b);
            if (high != null && low != null && high < low) return new Packet(null, Reason.INVALID_FIELDS);
            return new Packet(new Quote(token, price, quantity, average, volume, buy, sell,
                    open, high, low, close, traded, exchange, bids, asks), null);
        } catch (IllegalArgumentException invalid) {
            return new Packet(null, Reason.INVALID_FIELDS);
        }
    }

    private static List<Depth> depth(ByteBuffer b) {
        var result = new ArrayList<Depth>(5);
        for (int level = 0; level < 5; level++) {
            long qty = unsigned(b);
            Integer price = price(b.getInt());
            int orders = Short.toUnsignedInt(b.getShort());
            b.getShort(); // Provider padding carries no normalized information.
            if (price == null && (qty != 0 || orders != 0)) throw new IllegalArgumentException("Invalid empty depth");
            result.add(new Depth(qty, price, orders));
        }
        return List.copyOf(result);
    }

    private static Integer price(int paise) {
        if (paise < 0) throw new IllegalArgumentException("Invalid equity price");
        return paise == 0 ? null : paise;
    }

    private static long unsigned(ByteBuffer b) { return Integer.toUnsignedLong(b.getInt()); }
    private static Instant timestamp(long epochSecond) {
        return epochSecond == 0 ? null : Instant.ofEpochSecond(epochSecond);
    }
}
