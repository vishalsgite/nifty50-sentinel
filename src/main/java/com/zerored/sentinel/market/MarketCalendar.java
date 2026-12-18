package com.zerored.sentinel.market;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

import com.zerored.sentinel.reference.ReferenceData.CalendarReference;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;

import static com.zerored.sentinel.market.MarketData.*;

public final class MarketCalendar {
    public record Window(Phase phase, Instant from, Instant to) {}
    public record Edition(int schemaVersion, Scope scope, String id, String version, String zone, String evidence,
                          Instant effectiveFrom, Instant effectiveTo, Instant knownAt, Instant expiresAt,
                          List<Window> windows) {}

    private final Edition edition;
    private final List<Window> windows;

    public MarketCalendar(Edition edition) {
        this.edition = edition;
        if (edition == null) {
            windows = List.of();
            return;
        }
        if (edition.schemaVersion() != 1 || edition.scope() == null
                || !ReferenceFormat.matches(edition.id(), ReferenceFormat.LABEL)
                || !ReferenceFormat.matches(edition.version(), ReferenceFormat.LABEL)
                || !ReferenceFormat.matches(edition.evidence(), ReferenceFormat.LABEL)
                || !ZoneId.of("Asia/Kolkata").getId().equals(edition.zone())
                || !ReferenceFormat.instant(edition.effectiveFrom()) || !ReferenceFormat.instant(edition.effectiveTo())
                || !edition.effectiveFrom().isBefore(edition.effectiveTo())
                || !ReferenceFormat.instant(edition.knownAt()) || !ReferenceFormat.instant(edition.expiresAt())
                || !edition.knownAt().isBefore(edition.expiresAt()) || edition.windows() == null
                || edition.windows().isEmpty() || edition.windows().size() > 1800) {
            throw new IllegalArgumentException("Invalid market calendar edition");
        }
        for (var window : edition.windows()) {
            if (window == null || window.phase() == null || window.phase() == Phase.UNKNOWN
                    || !ReferenceFormat.instant(window.from()) || !ReferenceFormat.instant(window.to())
                    || !window.from().isBefore(window.to()) || window.from().isBefore(edition.effectiveFrom())
                    || window.to().isAfter(edition.effectiveTo())) {
                throw new IllegalArgumentException("Invalid market calendar window");
            }
        }
        windows = edition.windows().stream().sorted(Comparator.comparing(Window::from)).toList();
        for (int i = 1; i < windows.size(); i++) {
            if (windows.get(i).from().isBefore(windows.get(i - 1).to())) {
                throw new IllegalArgumentException("Overlapping market calendar windows");
            }
        }
    }

    public static MarketCalendar load(Path file, String approvedSha256) {
        if (!ReferenceFormat.matches(approvedSha256,ReferenceFormat.HEX_SHA)
                || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Approved regular calendar artifact required");
        }
        try (var input = Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(1_048_577);
            if (bytes.length > 1_048_576 || !MarketNormalizer.digest(bytes).equals(approvedSha256)) {
                throw new IllegalArgumentException("Calendar artifact exceeded its limit or failed its approved SHA-256");
            }
            try {
                return new MarketCalendar(ReferenceFormat.mapper().readValue(bytes,Edition.class));
            } catch (RuntimeException malformed) {
                throw new IllegalArgumentException("Invalid calendar artifact");
            }
        } catch (IOException failure) {
            throw new IllegalArgumentException("Calendar artifact could not be read");
        }
    }

    public List<Window> windowsBetween(Instant from, Instant to) {
        return windows.stream().filter(window -> !window.from().isBefore(from) && !window.to().isAfter(to)).toList();
    }

    public boolean qualifiedFor(Scope scope, CalendarReference reference, Instant from, Instant to,
                                Instant knownBefore, Instant now) {
        return edition != null && reference != null && scope == edition.scope() && edition.id().equals(reference.id())
                && edition.version().equals(reference.version()) && edition.evidence().equals(reference.evidence())
                && edition.zone().equals(reference.zone()) && !from.isBefore(edition.effectiveFrom())
                && !to.isAfter(edition.effectiveTo()) && edition.knownAt().isBefore(knownBefore)
                && now.isBefore(edition.expiresAt())
                && windows.stream().noneMatch(window -> window.from().isBefore(to) && from.isBefore(window.to())
                        && (window.from().isBefore(from) || window.to().isAfter(to)));
    }

    /** The full source-second must fall inside an evidenced interval. */
    public SessionWindow classify(MarketRoster roster, Instant sourceSecond, Instant received) {
        if (sourceSecond == null || !known(roster, received)) return unknown();
        int low = 0, high = windows.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            var candidate = windows.get(mid);
            if (sourceSecond.isBefore(candidate.from())) high = mid - 1;
            else if (!sourceSecond.isBefore(candidate.to())) low = mid + 1;
            else {
                if (sourceSecond.plus(1, ChronoUnit.SECONDS).isAfter(candidate.to())) return unknown();
                return new SessionWindow(candidate.phase(), candidate.from(), candidate.to(), edition.id(),
                        edition.version(), edition.evidence());
            }
        }
        return unknown();
    }

    boolean coversContinuous(MarketRoster roster, Instant from, Instant until, Instant at) {
        var session = classify(roster, at.truncatedTo(ChronoUnit.SECONDS), at);
        return session.continuous() && !from.isBefore(session.from()) && !until.isAfter(session.to())
                && !until.isAfter(edition.expiresAt());
    }

    private boolean known(MarketRoster roster, Instant received) {
        CalendarReference ref = roster.calendar();
        return edition != null && ref != null && edition.scope() == roster.scope() && edition.id().equals(ref.id())
                && edition.version().equals(ref.version()) && edition.evidence().equals(ref.evidence())
                && edition.zone().equals(ref.zone()) && edition.knownAt().isBefore(received)
                && received.isBefore(edition.expiresAt());
    }

    private SessionWindow unknown() { return new SessionWindow(Phase.UNKNOWN, null, null, null, null, null); }
}
