package com.zerored.sentinel.market.bss;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsServer;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.zerored.sentinel.market.bss.BrokerSessions.*;
import static org.assertj.core.api.Assertions.*;

class HttpBrokerSessionsTest {
    @TempDir Path temporary;

    @Test
    void usesOnlyPinnedConsumerRoutesOverVerifiedTls() throws Exception {
        var context = tls();
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setHttpsConfigurator(new HttpsConfigurator(context.server()));
        var token = UUID.randomUUID().toString() + UUID.randomUUID();
        var id = UUID.randomUUID();
        var state = new AtomicReference<>("OK");
        var requests = new ArrayList<String>();
        var now = Instant.now().minusSeconds(1);
        var account = new Account("fixture-owner","KITE","fixture-account","fixture-application");
        var status = new Status(new Metadata(account,8,7,id,State.ACTIVE,now.plusSeconds(3600),now,now,
                now.plusSeconds(60),true,null),"sentinel",1);

        server.createContext("/internal/v1/kite/", ex -> {
            try {
                if (!("Bearer " + token).equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                    reply((HttpsExchange)ex,401,null);
                    return;
                }
                String path = ex.getRequestURI().toString();
                synchronized (requests) { requests.add(ex.getRequestMethod() + " " + path); }
                if ("REDIRECT".equals(state.get())) {
                    ex.getResponseHeaders().set("Location","https://127.0.0.1:1/denied");
                    reply((HttpsExchange)ex,307,null);
                } else if ("LARGE".equals(state.get())) {
                    reply((HttpsExchange)ex,200,new byte[20_000]);
                } else if (path.endsWith("/status")) reply((HttpsExchange)ex,200,status);
                else if (path.endsWith("/credentials?generation=7")) {
                    reply((HttpsExchange)ex,200,new Credentials(status,"fixture-public-key","fixture-opaque-value"));
                } else if (path.endsWith("/socket-owner")) {
                    var command = ReferenceFormat.mapper().readTree(ex.getRequestBody().readNBytes(2048));
                    reply((HttpsExchange)ex,200,new Allocation("sentinel",1,UUID.fromString(command.path("instanceId").asString()),now));
                } else if (path.endsWith("/recheck") || path.endsWith("/release")) reply((HttpsExchange)ex,204,null);
                else reply((HttpsExchange)ex,409,null);
            } finally { ex.close(); }
        });
        server.start();
        try {
            var base = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            var trusted = HttpClient.newBuilder().sslContext(context.client()).followRedirects(HttpClient.Redirect.NEVER).build();
            var consumer = new HttpBrokerSessions(base,token,Duration.ofSeconds(2),trusted);
            assertThat(consumer.status()).isEqualTo(status);
            assertThat(consumer.credentials(7).status()).isEqualTo(status);
            assertThat(consumer.claim(id).instanceId()).isEqualTo(id);
            consumer.recheck(7);
            consumer.release(id);
            synchronized (requests) {
                assertThat(requests).containsExactly("GET /internal/v1/kite/status","GET /internal/v1/kite/credentials?generation=7",
                        "POST /internal/v1/kite/socket-owner","POST /internal/v1/kite/recheck","POST /internal/v1/kite/socket-owner/release");
            }
            assertThatThrownBy(() -> consumer.credentials(6)).isInstanceOfSatisfying(Unavailable.class,e -> assertThat(e.status()).isEqualTo(409));
            var unauthorized = new HttpBrokerSessions(base,"x".repeat(40),Duration.ofSeconds(2),trusted);
            assertThatThrownBy(unauthorized::status).isInstanceOfSatisfying(Unavailable.class,e -> assertThat(e.status()).isEqualTo(401));
            state.set("REDIRECT");
            assertThatThrownBy(consumer::status).isInstanceOfSatisfying(Unavailable.class,e -> assertThat(e.status()).isEqualTo(307));
            state.set("LARGE");
            assertThatThrownBy(consumer::status).isInstanceOf(Unavailable.class);
            var untrusted = new HttpBrokerSessions(base,token,Duration.ofSeconds(2));
            assertThatThrownBy(untrusted::status).isInstanceOfSatisfying(Unavailable.class,e -> assertThat(e.status()).isZero());
            var wrongHost = new HttpBrokerSessions(URI.create("https://localhost:" + server.getAddress().getPort()),token,
                    Duration.ofSeconds(2),trusted);
            assertThatThrownBy(wrongHost::status).isInstanceOfSatisfying(Unavailable.class,e -> assertThat(e.status()).isZero());
        } finally { server.stop(0); }
    }

    @Test
    void rejectsStaleOrMismatchedMetadataAndClearsTerminalGeneration() {
        var now = Instant.parse("2026-12-18T04:00:00Z");
        var account = new Account("owner","KITE","account","app");
        var policy = new SessionAuthority(new SessionAuthority.Policy("sentinel",account,"supported-public-key",
                Duration.ofSeconds(3),Duration.ofMinutes(3),Duration.ofSeconds(1),1),Scope.SYNTHETIC);
        var id = UUID.randomUUID();
        var current = new Status(new Metadata(account,10,5,id,State.ACTIVE,now.plusSeconds(60),now,now,
                now.plusSeconds(10),true,null),"sentinel",1);
        assertThat(policy.status(current,now)).isEqualTo(SessionAuthority.Decision.CURRENT);
        assertThat(policy.credential(new Credentials(current,"supported-public-key","synthetic-value"),now)).isTrue();
        assertThat(policy.access(now.plusSeconds(2))).isNotNull();
        assertThat(policy.access(now.plusSeconds(3))).isNull();
        var stale = new Status(new Metadata(account,9,4,UUID.randomUUID(),State.ACTIVE,now.plusSeconds(60),now,now,
                now.plusSeconds(10),true,null),"sentinel",1);
        assertThat(policy.status(stale,now.plusSeconds(4))).isEqualTo(SessionAuthority.Decision.STALE);
        assertThat(policy.access(now.plusSeconds(4))).isNull();
        var revoked = new Status(new Metadata(account,11,5,id,State.REVOKED,now.plusSeconds(60),now,now,
                null,false,null),"sentinel",1);
        assertThat(policy.status(revoked,now.plusSeconds(5))).isEqualTo(SessionAuthority.Decision.WITHHELD);
        assertThat(policy.access(now.plusSeconds(5))).isNull();
        assertThat(policy.status(new Status(current.session(),"different-consumer",1),now.plusSeconds(6)))
                .isEqualTo(SessionAuthority.Decision.BINDING_MISMATCH);
    }

    private record Context(SSLContext server, SSLContext client) {}

    private Context tls() throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool");
        String password = UUID.randomUUID().toString();
        Path file = temporary.resolve("fixture-tls.p12");
        var process = new ProcessBuilder(keytool.toString(),"-genkeypair","-alias","fixture","-keyalg","EC","-validity","2",
                "-storetype","PKCS12","-keystore",file.toString(),"-storepass",password,"-dname","CN=isolated-fixture",
                "-ext","SAN=IP:127.0.0.1","-noprompt").redirectErrorStream(true).start();
        try {
            assertThat(process.waitFor(15,TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isZero();
        } finally { if (process.isAlive()) process.destroyForcibly(); }
        var store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(file)) { store.load(in,password.toCharArray()); }
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,password.toCharArray());
        var trustStore = KeyStore.getInstance("PKCS12");
        trustStore.load(null,null);
        trustStore.setCertificateEntry("fixture",store.getCertificate("fixture"));
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustStore);
        var server = SSLContext.getInstance("TLS");
        server.init(keys.getKeyManagers(),null,null);
        var client = SSLContext.getInstance("TLS");
        client.init(null,trust.getTrustManagers(),null);
        return new Context(server,client);
    }

    private static void reply(HttpsExchange exchange,int code,Object value) throws IOException {
        if (value == null) { exchange.sendResponseHeaders(code,-1); return; }
        byte[] bytes = value instanceof byte[] raw ? raw : ReferenceFormat.mapper().writeValueAsBytes(value);
        exchange.getResponseHeaders().set("Content-Type","application/json");
        exchange.sendResponseHeaders(code,bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
