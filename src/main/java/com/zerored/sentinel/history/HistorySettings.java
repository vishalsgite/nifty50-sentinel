package com.zerored.sentinel.history;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import static com.zerored.sentinel.history.History.*;

@ConfigurationProperties("sentinel.history")
public record HistorySettings(boolean enabled, URI fixtureEndpoint, String readBearer, String operatorBearer,
                              Path calendarFile, String calendarSha256, Instant fixtureExpiresAt,
                              @DefaultValue("KITE") String referenceProvider,
                              @DefaultValue("UNKNOWN") Basis fixtureBasis,
                              @DefaultValue({"MINUTE","FIVE_MINUTES","FIFTEEN_MINUTES","DAILY"}) Set<Interval> intervals,
                              @DefaultValue("366") int maximumDays,
                              @DefaultValue("1440") int candlesPerRequest,
                              @DefaultValue("20000") int maximumWindows,
                              @DefaultValue("100000") int maximumPlannedCandles,
                              @DefaultValue("2") int workers,
                              @DefaultValue("3") int requestsPerSecond,
                              @DefaultValue("3") int attempts,
                              @DefaultValue("5s") Duration timeout,
                              @DefaultValue("45s") Duration lease,
                              @DefaultValue("500ms") Duration pollDelay,
                              @DefaultValue("7d") Duration retention) {
    public HistorySettings {
        if (enabled && (!KiteHistoryFixture.loopback(fixtureEndpoint)
                || !bearer(readBearer) || !bearer(operatorBearer) || readBearer.equals(operatorBearer)
                || calendarFile == null || !ReferenceFormat.matches(calendarSha256, ReferenceFormat.HEX_SHA)
                || !ReferenceFormat.instant(fixtureExpiresAt)
                || !"KITE".equals(referenceProvider)
                || fixtureBasis == null || intervals == null || intervals.isEmpty()
                || candlesPerRequest < 1 || candlesPerRequest > 1440 || maximumDays < 1 || maximumDays > 3660 || maximumWindows < 1 || maximumWindows > 100_000
                || maximumPlannedCandles < 1 || maximumPlannedCandles > 250_000 || workers < 1 || workers > 8 || requestsPerSecond < 1 || requestsPerSecond > 3
                || attempts < 1 || attempts > 12 || !bounded(timeout, Duration.ofSeconds(30))
                || !bounded(lease, Duration.ofMinutes(5)) || lease.compareTo(timeout.plusSeconds(15)) <= 0
                || !bounded(pollDelay, Duration.ofMinutes(5))
                || !bounded(retention, Duration.ofDays(31)))) {
            throw new IllegalArgumentException("Invalid historical fixture configuration");
        }
        if (intervals != null) intervals = Set.copyOf(intervals);
    }

    private static boolean bearer(String value) {
        return ReferenceFormat.matches(value, "[A-Za-z0-9_-]{32,160}");
    }

    private static boolean bounded(Duration value, Duration maximum) {
        return value != null && value.toMillis() >= 1 && value.compareTo(maximum) <= 0;
    }
}
