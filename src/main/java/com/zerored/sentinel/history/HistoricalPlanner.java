package com.zerored.sentinel.history;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.reference.ReferenceData.ListingStatus;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQuery.Response;
import com.zerored.sentinel.reference.ReferenceQuery.Status;
import com.zerored.sentinel.reference.ReferenceQueryService;

import static com.zerored.sentinel.history.History.*;

final class HistoricalPlanner {
    private final ReferenceQueryService reference;
    private final MarketCalendar calendar;
    private final HistorySettings settings;
    private final Clock clock;

    HistoricalPlanner(ReferenceQueryService reference, MarketCalendar calendar, HistorySettings settings, Clock clock) {
        this.reference = reference;
        this.calendar = calendar;
        this.settings = settings;
        this.clock = clock;
    }

    List<Window> plan(Plan plan) {
        Instant now = ReferenceFormat.now(clock);
        if (plan == null || plan.id() == null || plan.mode() == null || plan.from() == null || plan.toExclusive() == null
                || !plan.from().isBefore(plan.toExclusive()) || plan.from().getYear() < 1901
                || plan.toExclusive().isAfter(LocalDate.ofInstant(now, EXCHANGE_ZONE))
                || ChronoUnit.DAYS.between(plan.from(), plan.toExclusive()) > settings.maximumDays()
                || plan.listings() == null || plan.listings().size() > 100 || plan.intervals() == null
                || plan.intervals().isEmpty() || !settings.intervals().containsAll(plan.intervals())
                || plan.priority() < 0 || plan.priority() > 100
                || !ReferenceFormat.instant(plan.referenceKnownBefore()) || plan.referenceKnownBefore().isAfter(now)
                || plan.notBefore() != null && (!ReferenceFormat.instant(plan.notBefore())
                    || !plan.notBefore().isBefore(settings.fixtureExpiresAt()))) {
            throw new IllegalArgumentException("Invalid historical plan");
        }
        var planned = new ArrayList<Window>();
        long slots = 0;
        UUID refresh = plan.mode() == Mode.REPAIR || plan.mode() == Mode.RECONCILE ? plan.id() : null;
        for (LocalDate date = plan.from(); date.isBefore(plan.toExclusive()); date = date.plusDays(1)) {
            Instant from = date.atStartOfDay(EXCHANGE_ZONE).toInstant();
            Instant to = date.plusDays(1).atStartOfDay(EXCHANGE_ZONE).toInstant();
            var phases = calendar.windowsBetween(from, to);
            var continuous = phases.stream().filter(HistoricalPlanner::continuous).toList();
            Instant identityAt = continuous.isEmpty() ? from : continuous.getFirst().from();
            var universe = reference.universe(reference.cut(Scope.SYNTHETIC, identityAt, plan.referenceKnownBefore()));
            var members = new LinkedHashMap<UUID, Member>();
            if (universe.data() != null) {
                for (Member member : universe.data()) members.put(member.primaryListing().id(), member);
            }
            Set<UUID> targets = plan.listings().isEmpty() ? members.keySet() : plan.listings();
            if (targets.isEmpty()) {
                // A date with an unknown full-universe denominator still has a durable disposition.
                for (Interval interval : plan.intervals().stream().sorted().toList()) {
                    planned.add(excluded(date, interval, null, null, Disposition.REFERENCE_UNAVAILABLE,
                            "NO_QUALIFIED_MEMBERSHIP", refresh));
                }
            }
            for (UUID listing : targets.stream().sorted().toList()) {
                var member = members.get(listing);
                for (Interval interval : plan.intervals().stream().sorted().toList()) {
                    var dated = window(date, from, to, interval, listing, member, universe, phases, continuous,
                            plan.referenceKnownBefore(), now, refresh);
                    planned.addAll(split(dated));
                    slots += dated.slots().size() + dated.partialStamps().size();
                    if (slots > settings.maximumPlannedCandles()) throw new IllegalArgumentException("Plan exceeds candle cap");
                    if (planned.size() > settings.maximumWindows()) throw new IllegalArgumentException("Plan exceeds window cap");
                }
            }
        }
        if (planned.size() > settings.maximumWindows()) throw new IllegalArgumentException("Plan exceeds window cap");
        return List.copyOf(planned);
    }

    private List<Window> split(Window dated) {
        if (dated.excluded() != null || dated.slots().size() <= settings.candlesPerRequest()) return List.of(dated);
        var windows = new ArrayList<Window>();
        int size = dated.slots().size();
        for (int start = 0; start < size; start += settings.candlesPerRequest()) {
            int end = Math.min(size,start + settings.candlesPerRequest());
            var slots = dated.slots().subList(start,end);
            Instant until = end == size ? dated.requestTo() : dated.slots().get(end).stamp();
            windows.add(new Window(dated.provider(),dated.basis(),dated.interval(),dated.date(),dated.listing(),
                    dated.instrument(),dated.calendarSha256(),slots.getFirst().stamp(),until,slots,
                    end == size ? dated.partialStamps() : List.of(),null,null,dated.refresh()));
        }
        return windows;
    }

    private Window window(LocalDate date, Instant from, Instant to, Interval interval, UUID listing, Member member,
                          Response<List<Member>> universe, List<MarketCalendar.Window> phases,
                          List<MarketCalendar.Window> continuous, Instant knownBefore, Instant now, UUID refresh) {
        if (universe.status() != Status.AVAILABLE) {
            return excluded(date, interval, listing, null, Disposition.REFERENCE_UNAVAILABLE, universe.reason(), refresh);
        }
        if (member == null) return excluded(date, interval, listing, null, Disposition.NOT_MEMBER, "NOT_EFFECTIVE", refresh);
        var selected = member.primaryListing();
        var tokens = selected.mappings().stream().filter(mapping -> settings.referenceProvider().equals(mapping.provider()))
                .map(mapping -> mapping.token()).toList();
        String token = tokens.size() == 1 ? tokens.getFirst() : null;
        var instrument = new Instrument(member.companyId(), member.issuerId(), member.securityId(), listing,
                member.isin(), selected.symbol(), token, universe.provenance().editionId(), universe.membership().calendar());
        if (!calendar.qualifiedFor(Scope.SYNTHETIC, instrument.calendar(), from, to, knownBefore, now)) {
            return excluded(date, interval, listing, instrument, Disposition.CALENDAR_UNAVAILABLE, "CALENDAR_CUT_UNQUALIFIED", refresh);
        }
        if (continuous.isEmpty()) {
            var disposition = phases.stream().anyMatch(w -> w.phase() == Phase.HOLIDAY) ? Disposition.HOLIDAY
                    : phases.stream().anyMatch(w -> w.phase() == Phase.CLOSED) ? Disposition.CLOSED
                    : Disposition.CALENDAR_UNAVAILABLE;
            return excluded(date, interval, listing, instrument, disposition, "NO_EVIDENCED_CONTINUOUS_WINDOW", refresh);
        }
        if (selected.status() == ListingStatus.SUSPENDED) {
            return excluded(date, interval, listing, instrument, Disposition.SUSPENDED, "EFFECTIVE_LISTING_SUSPENDED", refresh);
        }
        if (!"NSE".equals(selected.exchange()) || !"CASH".equals(selected.segment()) || !"EQ".equals(selected.series())
                || token == null || !KiteHistoryFixture.nseToken(token)) {
            return excluded(date, interval, listing, instrument, Disposition.UNMAPPED, "NO_UNIQUE_NSE_EQUITY_TOKEN", refresh);
        }
        Instant end = continuous.getLast().to();
        var auctionEnd = phases.stream().filter(w -> w.phase() == Phase.CLOSING_AUCTION)
                .map(MarketCalendar.Window::to).max(Instant::compareTo).orElse(end);
        if (interval.daily() && auctionEnd.isAfter(end)) end = auctionEnd;
        if (universe.membership().effectiveTo() != null && end.isAfter(universe.membership().effectiveTo())) {
            return excluded(date, interval, listing, instrument, Disposition.REFERENCE_UNAVAILABLE, "IDENTITY_CHANGES_WITHIN_SESSION", refresh);
        }
        var slots = new ArrayList<Slot>();
        var partial = new ArrayList<Instant>();
        if (interval.daily()) {
            slots.add(new Slot(from, continuous.getFirst().from(), end));
        } else {
            for (var phase : continuous) {
                for (Instant stamp = phase.from(); stamp.isBefore(phase.to()); stamp = stamp.plus(interval.duration())) {
                    Instant slotEnd = stamp.plus(interval.duration());
                    if (slotEnd.isAfter(phase.to())) partial.add(stamp);
                    else slots.add(new Slot(stamp, stamp, slotEnd));
                }
            }
        }
        if (slots.isEmpty()) {
            return excluded(date, interval, listing, instrument, Disposition.PARTIAL, "NO_COMPLETE_INTERVAL", refresh);
        }
        return new Window("kite-fixture", settings.fixtureBasis(), interval, date, listing, instrument,
                settings.calendarSha256(), from, to, slots, partial, null, null, refresh);
    }

    private Window excluded(LocalDate date, Interval interval, UUID listing, Instrument instrument,
                            Disposition reason, String details, UUID refresh) {
        return new Window("kite-fixture", settings.fixtureBasis(), interval, date, listing, instrument,
                settings.calendarSha256(), null, null, List.of(), List.of(), reason, details, refresh);
    }

    private static boolean continuous(MarketCalendar.Window window) {
        return window.phase() == Phase.CONTINUOUS || window.phase() == Phase.SPECIAL_CONTINUOUS;
    }
}
