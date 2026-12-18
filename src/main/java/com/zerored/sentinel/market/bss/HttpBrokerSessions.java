package com.zerored.sentinel.market.bss;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.reference.ReferenceFormat;
import tools.jackson.databind.json.JsonMapper;

public final class HttpBrokerSessions implements BrokerSessions {
    private static final String ROOT = "/internal/v1/kite/";
    private static final int BODY_LIMIT = 16_384;
    private final URI base;
    private final String bearer;
    private final Duration timeout;
    private final HttpClient http;
    private final JsonMapper json = ReferenceFormat.mapper();

    public HttpBrokerSessions(URI base, String bearer, Duration timeout) {
        this(base, bearer, timeout, HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    // TLS test fixtures can supply a client scoped to their own ephemeral trust context.
    HttpBrokerSessions(URI base, String bearer, Duration timeout, HttpClient http) {
        if (base == null || !"https".equals(base.getScheme()) || base.getHost() == null
                || base.getRawAuthority() == null || base.getUserInfo() != null || base.getRawQuery() != null
                || base.getRawFragment() != null || !("".equals(base.getRawPath()) || "/".equals(base.getRawPath()))
                || bearer == null || !bearer.matches("[A-Za-z0-9_-]{32,192}")
                || http.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("Invalid BSS consumer transport configuration");
        }
        this.base = base;
        this.bearer = bearer;
        this.timeout = timeout;
        this.http = http;
    }

    @Override public Status status() throws Unavailable {
        return call("status", null, Status.class);
    }
    @Override public Credentials credentials(long generation) throws Unavailable {
        if (generation < 1) throw new IllegalArgumentException("Exact BSS generation required");
        return call("credentials?generation=" + generation, null, Credentials.class);
    }
    @Override public Allocation claim(UUID instanceId) throws Unavailable {
        return call("socket-owner", new Owner(instanceId), Allocation.class);
    }
    @Override public void release(UUID instanceId) throws Unavailable {
        call("socket-owner/release", new Owner(instanceId), Void.class);
    }
    @Override public void recheck(long generation) throws Unavailable {
        call("recheck", new Hint(generation), Void.class);
    }

    private <T> T call(String route, Object body, Class<T> type) throws Unavailable {
        var request = HttpRequest.newBuilder(base.resolve(ROOT + route)).header("Authorization", "Bearer " + bearer)
                .header("Accept", "application/json").timeout(timeout);
        if (body != null) request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
        var future = http.sendAsync(request.build(), info -> new BoundedBody(BODY_LIMIT));
        try {
            var response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (response.statusCode() != (type == Void.class ? 204 : 200)) throw new Unavailable(response.statusCode());
            if (type == Void.class) return null;
            try {
                return json.readValue(response.body(), type);
            } catch (RuntimeException malformed) {
                throw new Unavailable(422);
            }
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
            future.cancel(true);
            throw new Unavailable(0);
        } catch (InterruptedException failure) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new Unavailable(0);
        }
    }

    private record Owner(UUID instanceId) {}
    private record Hint(long generation) {}
}
