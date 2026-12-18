package com.zerored.sentinel.market;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.MarketNormalizer.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static org.assertj.core.api.Assertions.*;

class MarketWireTest {
    private static final Instant T = Instant.parse("2026-12-18T04:00:01Z");
    private static final long SEC = T.getEpochSecond();
    private final KiteCashDecoder decoder = new KiteCashDecoder(65_536, 250);

    @Test
    void allCashFullFieldsMatchIndependentBigEndianFixture() {
        var frame = frame(packet(token(3), SEC-2, SEC, 12_505,0x80000010L, 0xff000777L,48_200,44_300,4));
        var result = decoder.decode(frame).packets().getFirst().quote();
        assertThat(result.token()).isEqualTo(0x80000301L);
        assertThat(result.lastPricePaise()).isEqualTo(12_505);
        assertThat(result.lastTradeQuantity()).isEqualTo(2_147_483_664L);
        assertThat(result.averagePricePaise()).isEqualTo(12_501);
        assertThat(result.cumulativeVolume()).isEqualTo(4_278_191_991L);
        assertThat(result.aggregateBuyQuantity()).isEqualTo(48_200);
        assertThat(result.aggregateSellQuantity()).isEqualTo(44_300);
        assertThat(List.of(result.reportedOpenPaise(),result.reportedHighPaise(),
                result.reportedLowPaise(),result.reportedClosePaise())).containsExactly(12_423,16_238,11_345,12_001);
        assertThat(result.exchangeAt()).isEqualTo(T);
        assertThat(result.lastTradeAt()).isEqualTo(T.minusSeconds(2));
        assertThat(result.bids()).hasSize(5);
        assertThat(result.asks()).hasSize(5);
        assertThat(result.bids().getFirst()).isEqualTo(new Depth(844,12_495,57_300));
        assertThat(result.asks().getLast()).isEqualTo(new Depth(296,12_527,134));
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 28, 32, 44, 68, 188})
    void mixedFrameCountsUnsupportedModesWithoutDesynchronizing(int unsupported) {
        var parsed = decoder.decode(frame(new byte[unsupported],packet(token(2), SEC, SEC, 12345,2,900,80,90,0)));
        assertThat(parsed.rejection()).isNull();
        assertThat(parsed.packets().getFirst().rejection()).isEqualTo(Reason.PACKET_MODE);
        assertThat(parsed.packets().getLast().quote().token()).isEqualTo(token(2));
    }

    @Test
    void malformedFrameRejectsAsAUnitAndDoesNotPoisonTheNextFrame() {
        byte[] message = frame(packet(token(1),SEC,SEC,12345,1,90,5,6,0),new byte[44]);
        assertThat(decoder.decode(Arrays.copyOf(message,message.length-1)).rejection()).isEqualTo(Reason.FRAME_LAYOUT);
        assertThat(decoder.decode(Arrays.copyOf(message,message.length+1)).packets()).isEmpty();
        assertThat(decoder.decode(new byte[65_537]).rejection()).isEqualTo(Reason.FRAME_SIZE);
        assertThat(decoder.decode(new byte[]{0}).heartbeat()).isTrue();
        assertThat(decoder.decode(message).packets()).hasSize(2);
    }

    @Test
    void scopeInvalidPricesAndMissingTimestampsAreExplicit() {
        var parsed = decoder.decode(frame(packet(token(1)+1,SEC,SEC,12345,1,90,5,6,0),
                packet(token(2),SEC,SEC,-1,1,90,5,6,0),
                packet(token(3),0,0,12345,1,90,5,6,0)));
        assertThat(parsed.packets().get(0).rejection()).isEqualTo(Reason.NON_CASH_PACKET);
        assertThat(parsed.packets().get(1).rejection()).isEqualTo(Reason.INVALID_FIELDS);
        assertThat(parsed.packets().get(2).quote().exchangeAt()).isNull();
        assertThat(parsed.packets().get(2).quote().lastTradeAt()).isNull();
    }

    @Test
    void normalizationPinsEffectiveBindingAndDistinctEconomicIdentity() {
        var roster = roster(T);
        var test = new MarketNormalizer(decoder,calendar(roster,T),Duration.ofSeconds(1));
        var stream = new Stream(new Lease(Scope.SYNTHETIC, UUID.randomUUID(),1),1,2,UUID.randomUUID());
        var gate = new Admission(stream,roster,Set.of(token(0),token(1)),T.plusSeconds(600),"fixture",T.plusSeconds(3600),
                Duration.ofHours(1),true);
        byte[] identical = packet(token(0),SEC,SEC,12_500,5,650,10,20,0);
        var a = test.normalize(new Frame(gate,1,T,0L,frame(identical))).getFirst().observation();
        var replay = test.normalize(new Frame(gate,1,T,0L,frame(identical))).getFirst().observation();
        assertThat(a).isEqualTo(replay);
        assertThat(a.session().phase()).isEqualTo(Phase.SPECIAL_CONTINUOUS);
        assertThat(a.instrument().securityId()).isEqualTo(roster.authorized().get(token(0)).securityId());
        byte[][] distinct = {
            packet(token(0),SEC,SEC,12_500,6,650,10,20,0),
            packet(token(0),SEC,SEC,12_500,5,651,10,20,0),
            packet(token(0),SEC,SEC,12_500,5,650,11,20,0),
            packet(token(0),SEC,SEC,12_500,5,650,10,21,0),
            packet(token(0),SEC,SEC,12_500,5,650,10,20,1),
            packet(token(0),SEC,SEC,12_505,5,650,10,20,0)
        };
        var fieldChanges = test.normalize(new Frame(gate,2,T,0L,frame(distinct)));
        assertThat(fieldChanges).extracting(r -> r.observation().fingerprint()).doesNotHaveDuplicates().doesNotContain(a.fingerprint());

        var rejected = test.normalize(new Frame(gate,3,T,0L,frame(
                packet(token(49),SEC,SEC,12_500,5,650,10,20,0),
                packet(token(70),SEC,SEC,12_500,5,650,10,20,0),
                packet(token(0),SEC-100_000,SEC-100_000,12_500,5,650,10,20,0),
                packet(token(0),SEC+10,SEC+10,12_500,5,650,10,20,0))));
        assertThat(rejected).extracting(Receipt::reason).containsExactly(Reason.NOT_DISPATCHED,Reason.UNKNOWN_TOKEN,
                Reason.OUTSIDE_EFFECTIVE_INTERVAL,Reason.SOURCE_CLOCK);
    }

    @Test
    void calendarSeparatesPreOpenAndContinuousAndRejectsMismatchedScope() {
        var roster = roster(T);
        var windows = List.of(new MarketCalendar.Window(Phase.PRE_OPEN,T.minusSeconds(60),T),
                new MarketCalendar.Window(Phase.CONTINUOUS,T,T.plusSeconds(60)));
        var r = roster.calendar();
        var book = new MarketCalendar(new MarketCalendar.Edition(1,Scope.SYNTHETIC,r.id(),r.version(),r.zone(),r.evidence(),
                T.minusSeconds(60),T.plusSeconds(60),T.minusSeconds(120),T.plusSeconds(120),windows));
        assertThat(book.classify(roster,T.minusSeconds(1),T).phase()).isEqualTo(Phase.PRE_OPEN);
        assertThat(book.classify(roster,T,T).phase()).isEqualTo(Phase.CONTINUOUS);
        assertThat(book.classify(roster,T.plusSeconds(60),T).phase()).isEqualTo(Phase.UNKNOWN);
        assertThat(book.classify(roster,T,T.plusSeconds(120)).phase()).isEqualTo(Phase.UNKNOWN);
    }

    @Test
    void bindsApprovedCalendarBytesAndRecordsBoundedMeters(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        var roster = roster(T);
        var ref = roster.calendar();
        var edition = new MarketCalendar.Edition(1,Scope.SYNTHETIC,ref.id(),ref.version(),ref.zone(),ref.evidence(),
                T.minusSeconds(60),T.plusSeconds(60),T.minusSeconds(61),T.plusSeconds(120),
                List.of(new MarketCalendar.Window(Phase.CONTINUOUS,T.minusSeconds(60),T.plusSeconds(60))));
        byte[] bytes = com.zerored.sentinel.reference.ReferenceFormat.mapper().writeValueAsBytes(edition);
        var file = java.nio.file.Files.write(dir.resolve("calendar.json"),bytes);
        assertThatThrownBy(() -> MarketCalendar.load(file,"0".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        var book = MarketCalendar.load(file,digest(bytes));
        assertThat(book.classify(roster,T,T).phase()).isEqualTo(Phase.CONTINUOUS);

        var registry = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        try {
            var meters = new MarketMeters(registry);
            var stream = new Stream(new Lease(Scope.SYNTHETIC,UUID.randomUUID(),1),1,1,UUID.randomUUID());
            var gate = new Admission(stream,roster,Set.of(token(0)),T.plusSeconds(10),"test",
                    T.plusSeconds(10),Duration.ofHours(1),false);
            var normalizer = new MarketNormalizer(decoder,book,Duration.ofSeconds(2));
            var row = normalizer.normalize(new Frame(gate,1,T,System.nanoTime(),
                    frame(packet(token(0),SEC,SEC,12_500,7,425,5,8,0)))).getFirst();
            meters.decoded(row);
            meters.committed(new Result(row,Disposition.ACCEPTED,row.id(),null),System.nanoTime());
            assertThat(registry.get("sentinel.market.latency").tag("stage","normalize").timer().count()).isOne();
            assertThat(registry.get("sentinel.market.receipt").tag("disposition","accepted").counter().count()).isEqualTo(1);
        } finally {
            registry.close();
        }
    }

    @Test
    void noSyntheticCredentialCanReachTheLiveTransport() {
        var config = new MarketSettings.Broker(java.net.URI.create("wss://ws.kite.trade/"),null,null,null,null,null,1,
                Duration.ofSeconds(1),Duration.ofSeconds(1),Duration.ofSeconds(1),Duration.ofSeconds(1),
                Duration.ofSeconds(1),Duration.ofSeconds(2),Duration.ofSeconds(60),Duration.ofSeconds(2),
                Duration.ofSeconds(1),Duration.ofSeconds(1));
        var adapter = new KiteWebSocket(config,65_536);
        var access = new com.zerored.sentinel.market.bss.BrokerSessions.Access(Scope.SYNTHETIC,null,"fixture","fixture");
        assertThat(adapter.connect(access,null).toCompletableFuture().join().failure()).isEqualTo(BrokerSocket.Failure.REFUSED);
    }
}
