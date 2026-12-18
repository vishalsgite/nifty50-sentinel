package com.zerored.sentinel.market;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

import com.zerored.sentinel.market.bss.BrokerSessions.Access;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import tools.jackson.databind.json.JsonMapper;

public final class KiteWebSocket implements BrokerSocket {
    private final HttpClient client;
    private final URI base;
    private final Duration timeout;
    private final int maximumBytes;
    private final JsonMapper json = ReferenceFormat.mapper();

    public KiteWebSocket(MarketSettings.Broker settings, int maximumBytes) {
        base = settings.websocket();
        timeout = settings.upgradeTimeout();
        this.maximumBytes = maximumBytes;
        client = HttpClient.newBuilder().connectTimeout(settings.requestTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Override
    public CompletionStage<Upgrade> connect(Access access, Listener listener) {
        if (access == null || access.dataScope() != Scope.AUTHORITATIVE) {
            return CompletableFuture.completedFuture(new Upgrade(null, Failure.REFUSED));
        }
        URI uri = URI.create(base + "?api_key=" + encode(access.apiKey()) + "&access_token=" + encode(access.accessToken()));
        try {
            // Do not time out or cancel the returned future locally. The supervisor must see a late socket and close it.
            return client.newWebSocketBuilder().connectTimeout(timeout).buildAsync(uri, new Binary(listener))
                    .handle((socket, failure) -> failure == null
                            ? new Upgrade(new Sends(socket), null) : new Upgrade(null, classify(failure)));
        } catch (RuntimeException ignored) {
            return CompletableFuture.completedFuture(new Upgrade(null, Failure.UNCERTAIN));
        }
    }

    private Failure classify(Throwable error) {
        Throwable cause = error instanceof CompletionException ? error.getCause() : error;
        if (cause instanceof WebSocketHandshakeException rejected && rejected.getResponse() != null
                && rejected.getResponse().statusCode() != 101) {
            if (rejected.getResponse().statusCode() == 403) {
                Object body = rejected.getResponse().body();
                if (body instanceof byte[] bytes && bytes.length <= 4096 && tokenRejected(bytes)
                        || body instanceof String text && text.length() <= 4096
                        && tokenRejected(text.getBytes(StandardCharsets.UTF_8))) return Failure.TYPED_TOKEN_REJECTION;
            }
            return Failure.REFUSED;
        }
        return Failure.UNCERTAIN;
    }

    private boolean tokenRejected(byte[] body) {
        try { return "TokenException".equals(json.readTree(body).path("error_type").asString()); }
        catch (RuntimeException ignored) { return false; }
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private record Command(String a, Object v) {}

    private final class Sends implements Channel {
        private final WebSocket socket;
        private Sends(WebSocket socket) { this.socket = socket; }

        @Override public CompletionStage<Void> subscribe(List<Long> tokens) { return send("subscribe", tokens); }
        @Override public CompletionStage<Void> unsubscribe(List<Long> tokens) { return send("unsubscribe", tokens); }
        @Override public CompletionStage<Void> full(List<Long> tokens) {
            return tokens.isEmpty() ? CompletableFuture.completedFuture(null) : send("mode", List.of("full", tokens));
        }
        private CompletionStage<Void> send(String operation, List<?> value) {
            if (value.isEmpty()) return CompletableFuture.completedFuture(null);
            return socket.sendText(json.writeValueAsString(new Command(operation, value)), true).thenApply(ignored -> null);
        }
        @Override public void close() { socket.sendClose(WebSocket.NORMAL_CLOSURE, "retire"); }
        @Override public void abort() { socket.abort(); }
    }

    private final class Binary implements WebSocket.Listener {
        private final Listener listener;
        private ByteArrayOutputStream parts;
        private boolean reject;

        private Binary(Listener listener) { this.listener = listener; }
        @Override public void onOpen(WebSocket socket) { socket.request(1); }

        @Override public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
            if (!reject) {
                int previous = parts == null ? 0 : parts.size();
                if (data.remaining() > maximumBytes - previous) {
                    reject = true;
                    parts = null;
                    listener.frameTooLarge();
                } else if (parts == null && last) {
                    byte[] complete = new byte[data.remaining()];
                    data.get(complete);
                    listener.binary(complete);
                } else {
                    if (parts == null) parts = new ByteArrayOutputStream();
                    byte[] chunk = new byte[data.remaining()];
                    data.get(chunk);
                    parts.writeBytes(chunk);
                    if (last) listener.binary(parts.toByteArray());
                }
            }
            if (last) {
                parts = null;
                reject = false;
            }
            socket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onText(WebSocket socket, CharSequence ignored, boolean last) {
            // Text can contain private messages. It never enters a log or a data queue.
            socket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket socket, int code, String ignored) {
            if (code != 1006) listener.peerClosed();
            else listener.failed();
            return null;
        }
        @Override public void onError(WebSocket socket, Throwable ignored) { listener.failed(); }
    }
}
