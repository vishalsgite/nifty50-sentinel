package com.zerored.sentinel.history;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;
import com.zerored.sentinel.market.CandleMath;
import com.zerored.sentinel.market.MarketData;
import com.zerored.sentinel.market.store.CandleRevisions;
import com.zerored.sentinel.reference.ReferenceData;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.history.History.*;
import static com.zerored.sentinel.history.HistoryProvider.Error.*;
import static org.assertj.core.api.Assertions.*;

class HistoryContractTest {
    static final Instant OPEN = Instant.parse("2026-12-14T03:45:00Z");
    static final Instant LATER = Instant.parse("2026-12-18T00:00:00Z");
    static final Instant NEXT = OPEN.plusSeconds(86_400);
    static final UUID COMPANY = UUID.randomUUID(), ISSUER = UUID.randomUUID(), SECURITY = UUID.randomUUID(),
            LISTING = UUID.randomUUID(), EDITION = UUID.randomUUID();
    static final String HASH = "a".repeat(64);

    @Test
    void malformedCashFieldsAreCountedAndZeroVolumeRemainsAValue() throws Exception {
        var output = decode("""
                ["2026-12-14T09:15:00+0530",122.123456789012345678,124,121,123,0],
                ["2026-12-14T09:16:00+05:30",122,124,121,123,2147483660],
                ["2026-12-14T09:17:00+05:30",122,119,121,123,50],
                ["2026-12-14T09:18:00+05:30",0,124,0,123,50],
                ["2026-12-14T09:19:00Z",122,124,121,123,50],
                ["2026-12-14T09:20:00+05:30",122,124,121,123,4.5],
                ["2026-12-14T09:21:00+05:30",122,124,121,123,50,100]
                """);
        assertThat(output.candles()).hasSize(2);
        assertThat(output.malformed()).isEqualTo(5);
        assertThat(output.candles().getFirst().sourceTime()).isEqualTo(OPEN);
        assertThat(output.candles().getFirst().sourceTimestamp()).endsWith("+0530");
        assertThat(output.candles().getFirst().values().open()).isEqualByComparingTo("122.123456789012345678");
        assertThat(output.candles().getFirst().values().volume()).isZero();
        assertThat(output.candles().getLast().values().volume()).isEqualTo(2_147_483_660L);
        assertThat(output.publishedThrough()).isNull();
    }

    @Test
    void missingOutOfOrderDuplicatesAndConflictsAreIndependentlyAccounted() throws Exception {
        var output = decode("""
                ["2026-12-14T09:17:00+05:30",10,10,10,10,0],
                ["2026-12-14T09:15:00+05:30",10,10,10,10,0],
                ["2026-12-14T09:15:00+05:30",10.0,10,10,10,0],
                ["2026-12-14T09:17:00+05:30",11,11,11,11,0],
                ["2026-12-14T09:21:00+05:30",10,10,10,10,0]
                """);
        var result = HistoryAssessment.assess(window(Interval.MINUTE,3,null),output,LATER);
        assertThat(result.disposition()).isEqualTo(Disposition.CONFLICTING);
        assertThat(result.duplicates()).isOne();
        assertThat(result.missing()).containsExactly(OPEN.plusSeconds(60));
        assertThat(result.conflicting()).containsExactly(OPEN.plusSeconds(120));
        assertThat(result.rejected()).isOne();
        assertThat(result.accepted()).hasSize(1);
        assertThat(HistoryAssessment.assess(window(Interval.MINUTE,3,null),decode(""),LATER).disposition())
                .isEqualTo(Disposition.EMPTY);
        assertThat(HistoryAssessment.assess(window(Interval.MINUTE,3,null),output,OPEN).accepted()).isEmpty();
    }

    @Test
    void nonLoopbackRedirectsAndWrongDeliveryGenerationAreRefused() throws Exception {
        assertThat(KiteHistoryFixture.loopback(URI.create("https://api.kite.trade"))).isFalse();
        assertThat(KiteHistoryFixture.loopback(URI.create("http://127.0.0.1:8080@other.example:80"))).isFalse();
        var session = new AtomicReference<>(new KiteHistoryFixture.Generation(7,LATER.plusSeconds(100)));
        try (var server = new Loopback()) {
            var received = new AtomicReference<String>();
            server.operation.set(exchange -> {
                received.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().toASCIIString());
                assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("token fixture-key:fixture-7");
                session.set(new KiteHistoryFixture.Generation(8,LATER.plusSeconds(100)));
                send(exchange,200,"{\"status\":\"success\",\"data\":{\"candles\":[]}}");
            });
            var client = server.client(session,Duration.ofSeconds(2));
            assertThatThrownBy(() -> client.fetch(window(Interval.FIFTEEN_MINUTES,1,null))).hasMessage(SESSION_CHANGED.name());
            assertThat(received.get()).isEqualTo("GET /instruments/historical/2147483649/15minute"
                    + "?from=2026-12-14%2000:00:00&to=2026-12-14%2023:59:59&continuous=0&oi=0");
            var redirected = new AtomicInteger();
            server.operation.set(exchange -> {
                if (exchange.getRequestURI().getPath().equals("/other")) redirected.incrementAndGet();
                exchange.getResponseHeaders().add("Location","/other");
                send(exchange,302,"");
            });
            assertThatThrownBy(() -> client.fetch(window(Interval.DAILY,1,null))).hasMessage(INVALID_RESPONSE.name());
            assertThat(redirected.get()).isZero();
            session.set(null);
            assertThatThrownBy(() -> client.fetch(window(Interval.DAILY,1,null))).hasMessage(SESSION_UNAVAILABLE.name());
            session.set(new KiteHistoryFixture.Generation(8,LATER));
            assertThatThrownBy(() -> client.fetch(window(Interval.DAILY,1,null))).hasMessage(SESSION_UNAVAILABLE.name());
        }
    }

    @Test
    void throttlingTimeoutAndProviderErrorsHaveTypedOutcomes() throws Exception {
        try (var server = new Loopback()) {
            var session = new AtomicReference<>(new KiteHistoryFixture.Generation(1,LATER.plusSeconds(100)));
            var client = server.client(session,Duration.ofMillis(300));
            server.operation.set(exchange -> {
                exchange.getResponseHeaders().add("Retry-After","2");
                send(exchange,429,"{}");
            });
            assertThatThrownBy(() -> client.fetch(window(Interval.MINUTE,1,null)))
                    .isInstanceOfSatisfying(HistoryProvider.Failure.class, failure -> {
                        assertThat(failure.error()).isEqualTo(RATE_LIMITED);
                        assertThat(failure.retryAfter()).isEqualTo(Duration.ofSeconds(2));
                    });
            server.operation.set(exchange -> send(exchange,503,"{}"));
            assertThatThrownBy(() -> client.fetch(window(Interval.MINUTE,1,null))).hasMessage(TRANSIENT.name());
            server.operation.set(exchange -> {
                try { Thread.sleep(700); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                send(exchange,200,"{}");
            });
            assertThatThrownBy(() -> client.fetch(window(Interval.MINUTE,1,null))).hasMessage(TRANSIENT.name());
            server.operation.set(exchange -> {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                try { Thread.sleep(1_000); } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            });
            assertThatThrownBy(() -> client.fetch(window(Interval.MINUTE,1,null))).hasMessage(TRANSIENT.name());
            server.operation.set(exchange -> send(exchange,200,"{\"status\":\"success\",\"data\":{\"candles\":[]}}"));
            assertThat(server.client(session,Duration.ofSeconds(2)).fetch(window(Interval.MINUTE,1,null)).candles()).isEmpty();
            assertThat(HistoryWorker.retryDelay(1,Duration.ofSeconds(2))).isEqualTo(Duration.ofSeconds(2));
        }
    }

    @Test
    void independentShareRatioOracleIncludesReverseSplitAndBonus() {
        var original = revision(Basis.UNADJUSTED,Interval.DAILY,OPEN,"120");
        var actions = List.of(action(ReferenceData.ActionKind.SPLIT,NEXT,"4","1",1,UUID.randomUUID(),NEXT),
                action(ReferenceData.ActionKind.BONUS,NEXT.plusSeconds(1),"1","2",1,UUID.randomUUID(),NEXT),
                action(ReferenceData.ActionKind.SPLIT,NEXT.plusSeconds(2),"1","3",1,UUID.randomUUID(),NEXT));
        // Four shares times one and a half shares times one third equals two shares for each old share.
        var projected = HistoryAdjustments.splitAdjusted(original,actions,EDITION,NEXT.plusSeconds(2),LATER);
        assertThat(projected.values().close()).isEqualByComparingTo("60");
        assertThat(projected.values().volume()).isEqualByComparingTo("140");
        assertThat(projected.actions()).hasSize(3);
        assertThat(original.candle().values().close()).isEqualByComparingTo("120");
    }

    @Test
    void futureRevisionsAndFutureEffectiveActionsCannotChangeAnEarlierBasis() {
        var key = UUID.randomUUID();
        var original = revision(Basis.UNADJUSTED,Interval.DAILY,OPEN,"120");
        var earlier = action(ReferenceData.ActionKind.SPLIT,NEXT,"2","1",1,key,NEXT);
        var correction = action(ReferenceData.ActionKind.SPLIT,NEXT,"3","1",2,key,NEXT.plusSeconds(86_400));
        var set = List.of(earlier,correction);
        assertThat(HistoryAdjustments.splitAdjusted(original,set,EDITION,NEXT.minusSeconds(1),LATER).values().close())
                .isEqualByComparingTo("120");
        assertThat(HistoryAdjustments.splitAdjusted(original,set,EDITION,NEXT,NEXT.plusSeconds(86_400)).values().close())
                .isEqualByComparingTo("60");
        assertThat(HistoryAdjustments.splitAdjusted(original,set,EDITION,NEXT,LATER).values().close())
                .isEqualByComparingTo("40");
    }

    @Test
    void nonCashCapitalEventsAndAlreadyAdjustedPricesAreWithheld() {
        var original = revision(Basis.UNADJUSTED,Interval.DAILY,OPEN,"120");
        for (var kind : List.of(ReferenceData.ActionKind.RIGHTS,ReferenceData.ActionKind.MERGER,
                ReferenceData.ActionKind.DEMERGER,ReferenceData.ActionKind.SECURITY_REPLACEMENT)) {
            var result = HistoryAdjustments.splitAdjusted(original,
                    List.of(action(kind,NEXT,"3","1",1,UUID.randomUUID(),NEXT)),EDITION,NEXT,LATER);
            assertThat(result.reason()).isEqualTo("UNSUPPORTED_" + kind);
            assertThat(result.values()).isNull();
        }
        for (var basis : List.of(Basis.UNKNOWN,Basis.PROVIDER_ADJUSTED)) {
            assertThat(HistoryAdjustments.splitAdjusted(revision(basis,Interval.DAILY,OPEN,"120"),
                    List.of(),EDITION,NEXT,LATER).reason()).isEqualTo("SOURCE_PRICE_BASIS_NOT_UNADJUSTED");
        }
    }

    @Test
    void dividendReturnAddsCashWithoutAlteringHistoricalPrices() {
        var original = revision(Basis.UNADJUSTED,Interval.DAILY,OPEN,"100");
        var next = revision(Basis.UNADJUSTED,Interval.DAILY,NEXT,"98");
        var dividend = new ReferenceData.CorporateAction(UUID.randomUUID(),1,null,
                ReferenceData.ActionKind.DIVIDEND,ReferenceData.ActionStatus.EFFECTIVE,
                ISSUER,SECURITY,NEXT.minusSeconds(200),NEXT,NEXT,LocalDate.of(2026,12,15),null,"fixture-dividend",
                new ReferenceData.ActionTerms(null,null,BigDecimal.valueOf(5),"INR",null,null,null,null,null,null));
        assertThat(HistoryAdjustments.dailyReturn(original,next,List.of(dividend),EDITION,LATER).value())
                .isEqualByComparingTo("0.03");
        assertThat(HistoryAdjustments.splitAdjusted(original,List.of(dividend),EDITION,NEXT,LATER).values().close())
                .isEqualByComparingTo("100");
    }

    @Test
    void liveSnapshotDoesNotFillHistoricalVolumeOrReplaceARevision() {
        var historical = revision(Basis.UNADJUSTED,Interval.MINUTE,OPEN,"120");
        var session = new MarketData.SessionWindow(MarketData.Phase.CONTINUOUS,OPEN,OPEN.plusSeconds(300),
                "fixture","1","fixture");
        var candle = new CandleMath.Candle(new CandleMath.Bucket(1,OPEN,OPEN.plusSeconds(60)),12000,12000,12000,12000,
                null,31,false,false,true,true,3,3,session,List.of(UUID.randomUUID()));
        var live = new CandleRevisions.Revision(2,1L,LATER,LATER,HASH,candle);
        var comparison = HistoricalReconciliation.compare(historical,live);
        assertThat(comparison.disposition()).isEqualTo("SNAPSHOT_PARTIAL_OR_VOLUME_UNKNOWN");
        assertThat(comparison.pricesEqual()).isTrue();
        assertThat(comparison.exactVolumeEqual()).isNull();
        assertThat(HistoricalReconciliation.compare(revision(Basis.UNKNOWN,Interval.MINUTE,OPEN,"120"),live)
                .disposition()).isEqualTo("PRICE_BASIS_UNCOMPARABLE");
        assertThat(HistoricalReconciliation.compare(revision(Basis.UNADJUSTED,Interval.FIVE_MINUTES,OPEN,"120"),live)
                .disposition()).isEqualTo("SESSION_BOUNDARY_MISMATCH");
    }

    static Window window(Interval interval,int count,UUID refresh) {
        var reference = new ReferenceData.CalendarReference("fixture","1","Asia/Kolkata","fixture");
        var instrument = new Instrument(COMPANY,ISSUER,SECURITY,LISTING,"ZZ0000000000","TEST","2147483649",EDITION,reference);
        var slots = java.util.stream.IntStream.range(0,count).mapToObj(i -> {
            Instant stamp = OPEN.plusSeconds(i*60L);
            return new Slot(stamp,stamp,stamp.plusSeconds(60));
        }).toList();
        return new Window("kite-fixture",Basis.UNADJUSTED,interval,LocalDate.of(2026,12,14),LISTING,
                instrument,HASH,Instant.parse("2026-12-13T18:30:00Z"),Instant.parse("2026-12-14T18:30:00Z"),
                slots,List.of(),null,null,refresh);
    }

    private static Revision revision(Basis basis,Interval interval,Instant start,String price) {
        var value = new BigDecimal(price);
        return new Revision(UUID.randomUUID(),null,SECURITY,LISTING,EDITION,HASH,"kite-fixture",basis,interval,
                LocalDate.ofInstant(start,EXCHANGE_ZONE),start,start.plus(interval.daily() ? Duration.ofHours(6) : interval.duration()),
                new Candle(start,start.toString(),new Values(value,value,value,value,70)),null,LATER.minusSeconds(15),
                LATER.minusSeconds(10),null,HASH,1L,null);
    }

    private static ReferenceData.CorporateAction action(ReferenceData.ActionKind kind,Instant at,String newShares,
            String oldShares,int revision,UUID id,Instant published) {
        return new ReferenceData.CorporateAction(id,revision,revision == 1 ? null : revision-1,kind,
                ReferenceData.ActionStatus.EFFECTIVE,ISSUER,SECURITY,at.minusSeconds(500),published,at,
                LocalDate.ofInstant(at,EXCHANGE_ZONE),null,"fixture-numerical-oracle",
                new ReferenceData.ActionTerms(new BigDecimal(newShares),new BigDecimal(oldShares),null,null,
                        null,null,null,null,null,null));
    }

    static Batch decode(String rows) throws Exception {
        return KiteHistoryFixture.decode(("{\"status\":\"success\",\"data\":{\"candles\":[" + rows + "]}}")
                .getBytes(StandardCharsets.UTF_8),1);
    }

    interface Handler { void handle(com.sun.net.httpserver.HttpExchange exchange) throws java.io.IOException; }
    static final class Loopback implements AutoCloseable {
        final HttpServer server;
        final AtomicReference<Handler> operation = new AtomicReference<>();
        private final java.util.List<KiteHistoryFixture> clients = new java.util.ArrayList<>();
        private final java.util.concurrent.ExecutorService threads = java.util.concurrent.Executors.newCachedThreadPool();

        Loopback() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.setExecutor(threads);
            server.createContext("/",exchange -> {
                try { operation.get().handle(exchange); } finally { exchange.close(); }
            });
            server.start();
        }

        URI uri() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }

        KiteHistoryFixture client(AtomicReference<KiteHistoryFixture.Generation> sessions,Duration timeout) {
            var client = new KiteHistoryFixture(uri(),timeout,Clock.fixed(LATER,ZoneOffset.UTC),sessions::get);
            clients.add(client);
            return client;
        }

        @Override public void close() {
            server.stop(0);
            threads.shutdownNow();
            clients.forEach(KiteHistoryFixture::close);
        }
    }

    static void send(com.sun.net.httpserver.HttpExchange exchange,int status,String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status,bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length != 0) exchange.getResponseBody().write(bytes);
    }
}
