package com.zerored.sentinel.market;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.CalendarReference;
import com.zerored.sentinel.reference.ReferenceData.Scope;

import static com.zerored.sentinel.market.MarketData.*;

public final class WireFixture {
    private WireFixture() {}

    public static long token(int ordinal) { return 0x80000001L + 256L * ordinal; }

    public static byte[] packet(long token, long trade, long exchange, int price, long traded,
                                long volume, long buy, long sell, int depthVariant) {
        return output(out -> {
            out.writeInt((int) token);
            out.writeInt(price);
            out.writeInt((int) traded);
            out.writeInt(12_501);
            out.writeInt((int) volume);
            out.writeInt((int) buy);
            out.writeInt((int) sell);
            out.writeInt(12_423);
            out.writeInt(16_238);
            out.writeInt(11_345);
            out.writeInt(12_001);
            out.writeInt((int) trade);
            out.writeInt(-1);
            out.writeInt(0x78787878);
            out.writeInt(0x11111111);
            out.writeInt((int) exchange);
            for (int i = 0; i < 5; i++) {
                out.writeInt(840 + 2*i + depthVariant);
                out.writeInt(price - 10 - 2*i);
                out.writeShort(57_300 + i);
                out.writeShort(0xCCAA);
            }
            for (int i = 0; i < 5; i++) {
                out.writeInt(280 + 4*i);
                out.writeInt(price + 10 + 3*i);
                out.writeShort(130 + i);
                out.writeShort(0xCCAA);
            }
        });
    }

    public static byte[] frame(byte[]... packets) {
        return output(out -> {
            out.writeShort(packets.length);
            for (var packet : packets) {
                out.writeShort(packet.length);
                out.write(packet);
            }
        });
    }

    public static MarketRoster roster(Instant now) {
        var slots = new HashMap<Long, Binding>();
        for (int i = 0; i < 50; i++) {
            long token = token(i);
            slots.put(token,new Binding(token,id("company",i),id("issuer",i),id("security",i),id("listing",i),
                    "ZZ-FIXTURE-" + i,"SNTFIX" + i,"fixture-sector",new java.math.BigDecimal("0.02")));
        }
        return new MarketRoster("NIFTY_50",Scope.SYNTHETIC,id("edition",0),"ab".repeat(32),"demo-fixture",
                now.minusSeconds(86400),now.plusSeconds(86400),new CalendarReference("local-session","v1","Asia/Kolkata",
                "fixture-calendar"),slots,50,50,0,0,true,null);
    }

    public static MarketCalendar calendar(MarketRoster roster, Instant now) {
        Instant start = now.truncatedTo(ChronoUnit.HOURS).minusSeconds(3600);
        Instant end = start.plusSeconds(10800);
        return new MarketCalendar(new MarketCalendar.Edition(1,roster.scope(),roster.calendar().id(),
                roster.calendar().version(),roster.calendar().zone(),roster.calendar().evidence(),start,end,
                start.minusSeconds(1),end.plusSeconds(3600),
                java.util.List.of(new MarketCalendar.Window(Phase.SPECIAL_CONTINUOUS,start,end))));
    }

    public static UUID id(String prefix, int n) {
        return UUID.nameUUIDFromBytes((prefix+n).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] output(Emit emit) {
        try (var bytes = new ByteArrayOutputStream(); var out = new DataOutputStream(bytes)) {
            emit.write(out);
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private interface Emit { void write(DataOutputStream out) throws IOException; }
}
