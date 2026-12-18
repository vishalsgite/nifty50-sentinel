package com.zerored.sentinel.history;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.history.History.*;
import static com.zerored.sentinel.history.HistoryProvider.Error.*;

/** Kite wire contract exercised only against an explicitly enabled IPv4 loopback fixture. */
final class KiteHistoryFixture implements HistoryProvider {
    private static final int MAX_BYTES = 1_048_576;
    private static final int MAX_ROWS = 1_440;
    private static final DateTimeFormatter BOUND = DateTimeFormatter.ofPattern("uuuu-MM-dd'%20'HH:mm:ss");
    private static final tools.jackson.databind.json.JsonMapper DECIMALS = ReferenceFormat.mapper().rebuild()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private final URI root;
    private final Duration timeout;
    private final Clock clock;
    private final Supplier<Generation> sessions;
    private final HttpClient http;

    record Generation(long number, Instant expiresAt) {}

    KiteHistoryFixture(URI root, Duration timeout, Clock clock, Supplier<Generation> sessions) {
        if (!loopback(root)) throw new IllegalArgumentException("Historical HTTP fixture must be a fixed loopback origin");
        this.root = root;
        this.timeout = timeout;
        this.clock = clock;
        this.sessions = sessions;
        this.http = HttpClient.newBuilder().proxy(ProxySelector.of(null)).followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout).build();
    }

    static boolean loopback(URI uri) {
        return uri != null && "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                && uri.getPort() > 0 && uri.getPort() <= 65535 && uri.getUserInfo() == null
                && uri.getRawQuery() == null && uri.getFragment() == null
                && (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()));
    }

    static boolean nseToken(String token) {
        return token != null && token.matches("[1-9][0-9]{0,9}") && Long.parseLong(token) <= 0xffff_ffffL
                && (Long.parseLong(token) & 255L) == 1;
    }

    @Override
    public Batch fetch(Window request) throws Failure, InterruptedException {
        if (!nseToken(request.instrument().token()) || !request.requestTo().isAfter(request.requestFrom())
                || Duration.between(request.requestFrom(), request.requestTo()).compareTo(Duration.ofDays(1)) > 0) {
            throw new Failure(INVALID_RESPONSE);
        }
        var session = current();
        String from = BOUND.format(request.requestFrom().atZone(EXCHANGE_ZONE));
        String to = BOUND.format(request.requestTo().minusSeconds(1).atZone(EXCHANGE_ZONE));
        var path = "/instruments/historical/" + request.instrument().token() + "/" + request.interval().kiteName()
                + "?from=" + from + "&to=" + to + "&continuous=0&oi=0";
        var call = HttpRequest.newBuilder(root.resolve(path)).timeout(timeout)
                .header("X-Kite-Version", "3").header("Authorization", "token fixture-key:fixture-" + session.number())
                .GET().build();
        HttpResponse<byte[]> response;
        var delivery = http.sendAsync(call,ignored -> new LimitedBody());
        try {
            response = delivery.get(timeout.toNanos(),TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            delivery.cancel(true);
            throw interrupted;
        } catch (TimeoutException expired) {
            delivery.cancel(true);
            throw new Failure(TRANSIENT);
        } catch (ExecutionException failure) {
            for (Throwable cause=failure.getCause(); cause != null; cause=cause.getCause()) {
                if (cause instanceof BodyLimit) throw new Failure(INVALID_RESPONSE);
            }
            throw new Failure(TRANSIENT);
        }
        if (!session.equals(current())) throw new Failure(SESSION_CHANGED);
        int code = response.statusCode();
        if (code == 429) throw new Failure(RATE_LIMITED, retryAfter(response));
        if (code >= 500 || code == 408) throw new Failure(TRANSIENT);
        if (code == 401 || code == 403) throw new Failure(SESSION_UNAVAILABLE);
        if (code == 404 || code == 410) throw new Failure(UNAVAILABLE);
        if (code != 200) throw new Failure(INVALID_RESPONSE);
        return decode(response.body(), session.number());
    }

    static Batch decode(byte[] bytes, long generation) throws Failure {
        JsonNode rows;
        try {
            var root = DECIMALS.readTree(bytes);
            if (!"success".equals(root.path("status").asString()) || !root.path("data").path("candles").isArray()) {
                throw new Failure(INVALID_RESPONSE);
            }
            rows = root.path("data").path("candles");
        } catch (RuntimeException malformed) {
            throw new Failure(INVALID_RESPONSE);
        }
        if (rows.size() > MAX_ROWS) throw new Failure(INVALID_RESPONSE);
        var candles = new ArrayList<Candle>();
        int rejected = 0;
        for (JsonNode row : rows) {
            try {
                if (!row.isArray() || row.size() != 6 || !row.get(0).isString()
                        || !row.get(5).isIntegralNumber() || !row.get(5).canConvertToLong()) {
                    throw new IllegalArgumentException("Invalid row");
                }
                for (int i = 1; i <= 4; i++) {
                    if (!row.get(i).isNumber()) throw new IllegalArgumentException("Price is not numeric");
                }
                String timestamp = row.get(0).asString();
                if (timestamp.matches(".*[+-][0-9]{4}$")) {
                    timestamp = timestamp.substring(0, timestamp.length() - 2) + ":" + timestamp.substring(timestamp.length() - 2);
                }
                var time = OffsetDateTime.parse(timestamp, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
                if (!EXCHANGE_ZONE.getRules().getOffset(time.toInstant()).equals(time.getOffset())) {
                    throw new IllegalArgumentException("Unexpected cash-market offset");
                }
                candles.add(new Candle(time.toInstant(), row.get(0).asString(),
                        new Values(row.get(1).decimalValue(), row.get(2).decimalValue(),
                                row.get(3).decimalValue(), row.get(4).decimalValue(), row.get(5).longValue())));
            } catch (RuntimeException malformed) {
                rejected++;
            }
        }
        return new Batch(candles, rejected, null, generation, null, MarketNormalizer.digest(bytes));
    }

    private Generation current() throws Failure {
        var generation = sessions.get();
        if (generation == null || generation.number() <= 0 || generation.expiresAt() == null
                || !clock.instant().isBefore(generation.expiresAt())) throw new Failure(SESSION_UNAVAILABLE);
        return generation;
    }

    private Duration retryAfter(HttpResponse<?> response) {
        var value = response.headers().firstValue("Retry-After").orElse("");
        try {
            if (value.matches("[0-9]{1,9}")) return Duration.ofSeconds(Long.parseLong(value));
            return Duration.between(clock.instant(), ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (RuntimeException invalid) {
            return Duration.ZERO;
        }
    }

    @Override public void close() { http.close(); }

    private static final class BodyLimit extends IOException {}

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription candidate) {
            subscription = candidate;
            candidate.request(1);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > MAX_BYTES - bytes.size()) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyLimit());
                    return;
                }
                var data = new byte[buffer.remaining()];
                buffer.get(data);
                bytes.writeBytes(data);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) { result.completeExceptionally(failure); }
        @Override public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
