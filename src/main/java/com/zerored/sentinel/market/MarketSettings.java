package com.zerored.sentinel.market;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("sentinel.acquisition")
@Validated
public record MarketSettings(@DefaultValue("false") boolean enabled,
                             @Valid @DefaultValue Broker broker,
                             @Valid @DefaultValue Buffers buffers,
                             @Valid @DefaultValue Kafka kafka,
                             @Valid @DefaultValue Rights rights,
                             @Valid @DefaultValue CalendarInput calendar,
                             @DefaultValue ActivationApproval.Fileset approval,
                             @DefaultValue("30s") Duration startupTimeout) {
    public MarketSettings {
        duration(startupTimeout, 1000, 120_000, "startup timeout");
    }
    public record Broker(@DefaultValue("wss://ws.kite.trade/") URI websocket,
                         String owner, String account, String application, String apiKey, String consumerBearer,
                         @DefaultValue("1") @Min(1) @Max(3) int maximumSockets,
                         @DefaultValue("2s") Duration pollInterval,
                         @DefaultValue("2s") Duration requestTimeout,
                         @DefaultValue("15s") Duration upgradeTimeout,
                         @DefaultValue("10s") Duration idleTimeout,
                         @DefaultValue("4s") Duration closeTimeout,
                         @DefaultValue("30s") Duration maximumOutage,
                         @DefaultValue("3m") Duration maximumValidationAge,
                         @DefaultValue("15s") Duration expiryMargin,
                         @DefaultValue("5s") Duration subscriptionFreshness,
                         @DefaultValue("30s") Duration maxReconnectDelay) {
        public Broker {
            if (!"wss".equals(websocket.getScheme()) || !"ws.kite.trade".equalsIgnoreCase(websocket.getHost())
                    || websocket.getUserInfo() != null || websocket.getPort() != -1
                    || websocket.getQuery() != null || websocket.getFragment() != null
                    || !("/".equals(websocket.getPath()) || websocket.getPath().isEmpty())) {
                throw new IllegalArgumentException("Kite acquisition requires the documented WSS origin");
            }
            for (var duration : new Duration[]{pollInterval, requestTimeout, upgradeTimeout, idleTimeout, closeTimeout,
                    maximumOutage, maximumValidationAge, expiryMargin, subscriptionFreshness, maxReconnectDelay}) {
                duration(duration, 50, 900_000, "broker timing");
            }
            if (maximumOutage.compareTo(pollInterval) < 0 || expiryMargin.compareTo(maximumValidationAge) >= 0) {
                throw new IllegalArgumentException("Inconsistent broker eligibility timing");
            }
            if (consumerBearer != null && (!label(owner) || !label(account) || !label(application)
                    || apiKey == null || !apiKey.matches("[A-Za-z0-9_-]{4,128}")
                    || !consumerBearer.matches("[A-Za-z0-9_-]{32,192}"))) {
                throw new IllegalArgumentException("Incomplete BSS consumer binding");
            }
        }

        @Override public String toString() { return "Broker[credentials protected]"; }
    }

    public record Buffers(@DefaultValue("65536") @Min(188) @Max(262144) int maximumFrameBytes,
                          @DefaultValue("250") @Min(1) @Max(500) int maximumPackets,
                          @DefaultValue("256") @Min(8) @Max(1024) int queueFrames,
                          @DefaultValue("128") @Min(1) @Max(512) int batchObservations,
                          @DefaultValue("12ms") Duration batchDwell,
                          @DefaultValue("3s") Duration duplicateWindow,
                          @DefaultValue("2s") Duration futureClockAllowance,
                          @DefaultValue("30s") Duration drainTimeout) {
        public Buffers {
            duration(batchDwell, 1, 100, "batch dwell");
            duration(duplicateWindow, 10, 60_000, "duplicate window");
            duration(futureClockAllowance, 0, 60_000, "future clock allowance");
            duration(drainTimeout, 500, 120_000, "drain timeout");
            if ((long) maximumFrameBytes * queueFrames > 64L * 1024 * 1024) {
                throw new IllegalArgumentException("Configured maximum frame queue exceeds 64 MiB");
            }
        }
    }

    public record Kafka(String bootstrapServers, Path clientSecretsFile,
                        @DefaultValue("SSL") String securityProtocol,
                        @DefaultValue("128") @Min(1) @Max(512) int batchSize,
                        @DefaultValue("20s") Duration deliveryTimeout,
                        @DefaultValue("5s") Duration requestTimeout,
                        @DefaultValue("20ms") Duration pollInterval) {
        public Kafka {
            duration(deliveryTimeout, 500, 120_000, "Kafka delivery timeout");
            duration(requestTimeout, 100, 120_000, "Kafka request timeout");
            duration(pollInterval, 1, 5000, "Kafka polling interval");
            if (deliveryTimeout.compareTo(requestTimeout.plusMillis(5)) < 0
                    || !("SSL".equals(securityProtocol) || "SASL_SSL".equals(securityProtocol))) {
                throw new IllegalArgumentException("Kafka requires TLS and a consistent delivery timeout");
            }
        }

        @Override public String toString() { return "Kafka[securityProtocol=" + securityProtocol + "]"; }
    }

    public record Rights(String id, String referenceSource, Instant expiresAt,
                         @DefaultValue("false") boolean keepNormalized, @DefaultValue("false") boolean publishNormalized,
                         @DefaultValue("false") boolean allowUnclassifiedCollection, Duration retention) {
        public Rights {
            if ((id != null || keepNormalized || publishNormalized) && (!label(id) || !label(referenceSource)
                    || !com.zerored.sentinel.reference.ReferenceFormat.instant(expiresAt)
                    || retention == null || retention.isZero() || retention.isNegative()
                    || retention.compareTo(Duration.ofDays(3650)) > 0)) {
                throw new IllegalArgumentException("Incomplete or unbounded acquisition rights");
            }
        }
    }

    public record CalendarInput(Path file, String sha256) {
        public CalendarInput {
            if ((file != null || sha256 != null) && (file == null || sha256 == null || !sha256.matches("[a-f0-9]{64}"))) {
                throw new IllegalArgumentException("A calendar file and approved SHA-256 must be supplied together");
            }
        }
    }

    private static boolean label(String v) { return v != null && v.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,95}"); }

    private static void duration(Duration value, long minimumMs, long maximumMs, String purpose) {
        if (value.compareTo(Duration.ofMillis(minimumMs)) < 0 || value.compareTo(Duration.ofMillis(maximumMs)) > 0) {
            throw new IllegalArgumentException("Out of range acquisition setting: " + purpose);
        }
    }
}
