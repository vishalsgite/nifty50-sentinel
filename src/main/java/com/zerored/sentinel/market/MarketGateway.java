package com.zerored.sentinel.market;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.zerored.sentinel.market.bss.BrokerSessions;
import com.zerored.sentinel.market.bss.SessionAuthority;
import com.zerored.sentinel.market.store.MarketJournal;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.MarketNormalizer.*;

public final class MarketGateway {
    public enum State { WAITING, CONNECTING, RECONCILING, STREAMING, UNCERTAIN_CLOSURE, FENCED, STOPPING, STOPPED }
    public record Grant(String id, String referenceSource, Instant expiresAt, Duration retention,
                        boolean allowUnclassified, Instant collectionEndsAt) {
        public Grant(String id, String referenceSource, Instant expiresAt, Duration retention,
                     boolean allowUnclassified) {
            this(id, referenceSource, expiresAt, retention, allowUnclassified, expiresAt);
        }

        public Grant {
            if (!com.zerored.sentinel.reference.ReferenceFormat.matches(id,"[A-Za-z0-9._-]{1,96}")
                    || !com.zerored.sentinel.reference.ReferenceFormat.matches(referenceSource,"[a-z][a-z0-9-]{0,47}")
                    || expiresAt == null || collectionEndsAt == null || collectionEndsAt.isAfter(expiresAt)
                    || retention == null || retention.isNegative() || retention.isZero()
                    || retention.compareTo(Duration.ofDays(3650)) > 0) {
                throw new IllegalArgumentException("A bounded acquisition grant and reference source are required");
            }
        }
    }
    public record Health(State state, long generation, int slots, int charged, int expected, int desired,
                         int authorized, int dispatched, int firstObserved, int fresh,
                         java.math.BigDecimal freshWeight, boolean fullCoverage, long unqueuedFrames, long withheldFrames) {}

    private record Visibility(Attempt attempt, Admission admission) {}
    private final Lease lease;
    private final MarketJournal journal;
    private final BrokerSessions bss;
    private final SessionAuthority authority;
    private final BrokerSocket broker;
    private final Supplier<MarketRoster> reference;
    private final Predicate<Frame> intake;
    private final MarketSettings.Broker options;
    private final Grant rights;
    private final Clock clock;
    private final AtomicReference<Visibility> visible = new AtomicReference<>();
    private final AtomicLong overflow = new AtomicLong();
    private final AtomicLong withheld = new AtomicLong();
    private final List<Attempt> charges = new ArrayList<>(3);

    private MarketRoster roster;
    private Attempt active;
    private State state = State.WAITING;
    private Instant lastReference = Instant.EPOCH;
    private Instant nextPoll = Instant.EPOCH;
    private Instant nextConnect = Instant.EPOCH;
    private int retries;
    private boolean claiming;
    private boolean bssClaim;
    private int granted;
    private boolean shuttingDown;
    private boolean unopenedEpochUncertain;
    private boolean releaseLeaseWhenClosed = true;
    private volatile boolean receive = true;
    private long recheck;

    public MarketGateway(Lease lease, MarketJournal journal, BrokerSessions bss, SessionAuthority authority,
                         BrokerSocket broker, Supplier<MarketRoster> reference, Predicate<Frame> intake,
                         MarketSettings.Broker options, Grant rights, Clock clock) {
        this.lease = lease;
        this.journal = journal;
        this.bss = bss;
        this.authority = authority;
        this.broker = broker;
        this.reference = reference;
        this.intake = intake;
        this.options = options;
        this.rights = rights;
        this.clock = clock;
    }

    /** One serialized control loop. Transport callbacks only hand off bounded data or record lifecycle signals. */
    public synchronized void cycle() {
        if (state == State.STOPPED) return;
        Instant now = clock.instant();
        serviceCharges(now);
        if (shuttingDown) {
            finishStop(now);
            return;
        }
        if (!receive || !disarmUnopenedEpoch()) return;
        if (!journal.owns(lease)) {
            retire(now, false);
            state = State.FENCED;
            return;
        }
        if (!now.isBefore(nextPoll)) {
            nextPoll = now.plus(options.pollInterval());
            poll();
        }
        now = clock.instant();
        var access = authority.access(now);
        Instant until = usableUntil(now);
        if (access == null || access.dataScope() != lease.scope() || until == null || roster == null || !roster.validAt(now)) {
            retire(now, active != null);
            state = charges.isEmpty() ? State.WAITING : State.UNCERTAIN_CLOSURE;
            return;
        }
        if (active != null && (access.session().generation() != active.stream.generation()
                || !access.session().sessionId().equals(active.stream.sessionId())
                || !active.compatible(roster))) {
            retire(now, true);
        }
        if (active == null) {
            if (!now.isBefore(nextConnect) && charges.size() < authority.slots()
                    && charges.stream().noneMatch(Attempt::retirementWritesPending)) open(access, until, now);
            if (active == null) {
                state = charges.isEmpty() ? State.WAITING : State.UNCERTAIN_CLOSURE;
                return;
            }
        }

        var slot = active;
        if (!until.equals(slot.authorizedUntil)) {
            if (!journal.renew(slot.stream, access.session().revision(), until)) {
                retire(now, true);
                state = State.FENCED;
                return;
            }
            slot.authorizedUntil = until;
        }
        slot.bindingHistory.putAll(roster.authorized());
        if (slot.channel == null) {
            state = State.CONNECTING;
            return;
        }
        reconcile(slot, now, until);
    }

    private void poll() {
        try {
            var observed = bss.status();
            var decision = authority.status(observed, clock.instant());
            if (active != null && decision != SessionAuthority.Decision.STALE
                    && (decision != SessionAuthority.Decision.CURRENT
                    || observed.session().generation() != active.stream.generation()
                    || !observed.session().sessionId().equals(active.stream.sessionId()))) {
                retire(clock.instant(),true);
            }
            if (recheck != 0 && observed != null && observed.session() != null
                    && observed.session().generation() == recheck && decision != SessionAuthority.Decision.BINDING_MISMATCH
                    && decision != SessionAuthority.Decision.STALE) {
                long hint = recheck;
                recheck = 0;
                bss.recheck(hint);
            }
            if (decision == SessionAuthority.Decision.CURRENT && authority.access(clock.instant()) == null) {
                authority.credential(bss.credentials(observed.session().generation()), clock.instant());
            }
        } catch (BrokerSessions.Unavailable failure) {
            if (failure.withholds()) {
                authority.withhold();
                retire(clock.instant(),true);
            }
        }

        try {
            roster = reference.get();
            lastReference = clock.instant();
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException failure) {
            // Existing immutable scope has a bounded grace. It cannot authorize a new-cut observation after expiry.
        }
    }

    private Instant usableUntil(Instant now) {
        Instant until = authority.deadline(now);
        if (until == null || roster == null || !lease.scope().equals(roster.scope())
                || !rights.referenceSource().equals(roster.source())) return null;
        until = MarketRoster.earlier(until, rights.collectionEndsAt());
        until = MarketRoster.earlier(until, roster.validUntil());
        until = MarketRoster.earlier(until, lastReference.plus(options.maximumOutage()));
        return now.isBefore(until) ? until : null;
    }

    private void open(BrokerSessions.Access access, Instant until, Instant now) {
        try {
            claiming = true;
            var claimed = bss.claim(lease.owner());
            granted = authority.verifiedSlots(claimed, lease.owner(), clock.instant());
            bssClaim = claimed != null && lease.owner().equals(claimed.instanceId());
        } catch (BrokerSessions.Unavailable failure) {
            if (failure.withholds() && !bssClaim) claiming = false;
            if (failure.withholds() && failure.status() != 409) authority.withhold();
            delay(now);
            return;
        }
        if (granted <= charges.size()) {
            delay(now);
            return;
        }
        Stream stream;
        try {
            stream = journal.open(lease, access.session().generation(), access.session().revision(),
                    access.session().sessionId(), until);
        } catch (DataAccessException | TransactionException uncertain) {
            // A commit may have armed an epoch even though no socket construction was attempted.
            unopenedEpochUncertain = true;
            delay(now);
            return;
        }
        if (stream == null) {
            delay(now);
            return;
        }
        var slot = new Attempt(stream, now, roster, until);
        charges.add(slot);
        active = slot;
        if (!clock.instant().isBefore(until)) {
            slot.closed = true;
            retire(clock.instant(), false);
            return;
        }
        try {
            broker.connect(access, slot).whenComplete((opened, failure) -> slot.upgrade = failure == null && opened != null
                    ? opened : new BrokerSocket.Upgrade(null, BrokerSocket.Failure.UNCERTAIN));
        } catch (RuntimeException failure) {
            slot.upgrade = new BrokerSocket.Upgrade(null, BrokerSocket.Failure.UNCERTAIN);
        }
    }

    private void serviceCharges(Instant now) {
        for (var slot : List.copyOf(charges)) {
            var result = slot.upgrade;
            if (result != null && !slot.upgradeApplied) {
                slot.upgradeApplied = true;
                slot.channel = result.channel();
                if (slot.channel != null) slot.traffic = now;
                if (result.failure() != null) {
                    if (result.failure() == BrokerSocket.Failure.TYPED_TOKEN_REJECTION
                            && authority.reject(slot.stream.generation())) recheck = slot.stream.generation();
                    if (slot == active) retire(now, true);
                    if (result.failure() != BrokerSocket.Failure.UNCERTAIN) slot.closed = true;
                }
            }
            if (slot == active && (slot.failed || slot.closed
                    || slot.channel == null && due(now, slot.started, options.upgradeTimeout())
                    || slot.channel != null && due(now, slot.traffic, options.idleTimeout()))) {
                retire(now, true);
            }
            if (slot.retired != null) {
                driveClose(slot, now);
                persistRetirement(slot);
            }
            if (slot.closed && !slot.retirementWritesPending()) charges.remove(slot);
        }
    }

    private void driveClose(Attempt slot, Instant now) {
        if (slot.channel == null || slot.closed) return;
        if (!slot.closeSent) {
            slot.closeSent = true;
            try { slot.channel.close(); } catch (RuntimeException ignored) { }
        }
        if (!slot.closed && !slot.aborted && due(now, slot.retired, options.closeTimeout())) {
            slot.aborted = true;
            try { slot.channel.abort(); } catch (RuntimeException ignored) { }
        }
    }

    private void persistRetirement(Attempt slot) {
        try {
            if (!slot.disarmed) {
                journal.disarm(slot.stream);
                slot.disarmed = true;
            }
            if (slot.gapOwed) {
                long lost = slot.overflow.get();
                journal.gap(lease, slot.stream.epoch(), lost == 0 ? Reason.TRANSPORT_GAP : Reason.QUEUE_OVERFLOW,
                        lost == 0 ? null : lost);
                slot.gapOwed = false;
            }
        } catch (DataAccessException | TransactionException unavailable) {
            // The charged attempt remains visible to the control loop for exact cleanup.
        }
    }

    private boolean disarmUnopenedEpoch() {
        if (!unopenedEpochUncertain) return true;
        try {
            journal.disarmUnopened(lease);
            unopenedEpochUncertain = false;
            return true;
        } catch (DataAccessException | TransactionException unavailable) {
            return false;
        }
    }

    private void reconcile(Attempt slot, Instant now, Instant until) {
        Set<Long> desired = roster.authorized().keySet();
        if (slot.commands != null) {
            if (slot.commands.isCompletedExceptionally() || due(now, slot.sentAt, options.upgradeTimeout())
                    && !slot.commands.isDone()) {
                retire(now, true);
                state = State.UNCERTAIN_CLOSURE;
                return;
            }
            if (slot.commands.isDone()) {
                slot.dispatched = slot.target;
                slot.commands = null;
                retries = 0;
            }
        }
        var safe = new HashSet<>(slot.dispatched);
        safe.retainAll(desired);
        slot.observed.keySet().retainAll(safe);
        if (receive) visible.set(new Visibility(slot, new Admission(slot.stream, roster, safe, until, rights.id(),
                rights.expiresAt(), rights.retention(), rights.allowUnclassified())));
        if (slot.commands == null && !slot.dispatched.equals(desired)) {
            List<Long> additions = desired.stream().filter(token -> !slot.dispatched.contains(token)).sorted().toList();
            List<Long> removals = slot.dispatched.stream().filter(token -> !desired.contains(token)).sorted().toList();
            slot.target = Set.copyOf(desired);
            slot.sentAt = now;
            try {
                slot.commands = slot.channel.unsubscribe(removals)
                        .thenCompose(ignored -> slot.channel.subscribe(additions))
                        .thenCompose(ignored -> slot.channel.full(additions)).toCompletableFuture();
            } catch (RuntimeException failure) {
                slot.failed = true;
            }
        }
        state = slot.commands == null ? State.STREAMING : State.RECONCILING;
    }

    private void retire(Instant now, boolean gap) {
        visible.set(null);
        var slot = active;
        if (slot == null) return;
        active = null;
        slot.retired = now;
        slot.gapOwed = gap;
        driveClose(slot, now);
        persistRetirement(slot);
        delay(now);
    }

    private void delay(Instant now) {
        long maximum = options.maxReconnectDelay().toMillis();
        long base = Math.min(maximum, 250L << Math.min(retries++, 12));
        long jitter = Math.floorMod((long) lease.owner().hashCode() ^ retries, Math.max(1L, base / 4));
        nextConnect = now.plusMillis(Math.min(maximum, base + jitter));
    }

    private static boolean due(Instant now, Instant start, Duration limit) {
        return !now.isBefore(start.plus(limit));
    }

    /** Call after stopping the receipt source and draining the intake queue. */
    public synchronized void stop() {
        stop(true);
    }

    synchronized void stop(boolean releaseLease) {
        shuttingDown = true;
        releaseLeaseWhenClosed = releaseLease;
        finishStop(clock.instant());
    }

    public synchronized void stopReceipt() {
        receive = false;
        visible.set(null);
    }

    private void finishStop(Instant now) {
        state = State.STOPPING;
        retire(now, false);
        if (!charges.isEmpty() || !disarmUnopenedEpoch()) return;
        if (bssClaim || claiming) {
            try {
                bss.release(lease.owner());
                bssClaim = false;
                claiming = false;
            } catch (BrokerSessions.Unavailable uncertain) {
                return; // The exact claim and SQL owner remain in place until a safe retry or external fence.
            }
        }
        if (!releaseLeaseWhenClosed) return;
        try {
            if (journal.release(lease) || !journal.owns(lease)) state = State.STOPPED;
        } catch (DataAccessException | TransactionException unavailable) {
            // The serialized loop can retry the exact owner release after storage recovers.
        }
    }

    public void committed(Result result) {
        var current = visible.get();
        var observation = result.receipt().observation();
        if (current == null || observation == null || result.disposition() == Disposition.REJECTED
                || !current.admission().stream().equals(observation.delivery().stream())) return;
        long token = observation.instrument().token();
        if (current.admission().dispatched().contains(token)) {
            current.attempt().observed.merge(token, observation.receivedAt(), (a,b) -> a.isAfter(b) ? a : b);
        }
    }

    public synchronized Health health() {
        var connected = visible.get();
        var now = clock.instant();
        Set<Long> fresh = new HashSet<>();
        int first = 0, dispatched = 0;
        if (connected != null && now.isBefore(connected.admission().usableUntil())) {
            dispatched = connected.admission().dispatched().size();
            for (var item : connected.attempt().observed.entrySet()) {
                if (!connected.admission().dispatched().contains(item.getKey())) continue;
                first++;
                if (now.isBefore(item.getValue().plus(options.subscriptionFreshness()))) fresh.add(item.getKey());
            }
        }
        var session = authority.current();
        int expected = roster == null ? 0 : roster.expected();
        return new Health(state, session == null ? 0 : session.session().generation(), authority.slots(), charges.size(),
                expected, roster == null ? 0 : roster.members(), roster == null ? 0 : roster.authorized().size(),
                dispatched, first, fresh.size(), roster == null || connected == null ? null : roster.coveredWeight(fresh),
                expected > 0 && fresh.size() == expected, overflow.get(), withheld.get());
    }

    private final class Attempt implements BrokerSocket.Listener {
        private final Stream stream;
        private final Instant started;
        private final AtomicLong frames = new AtomicLong();
        private final AtomicLong overflow = new AtomicLong();
        private final ConcurrentHashMap<Long, Instant> observed = new ConcurrentHashMap<>();
        private volatile Instant traffic;
        private volatile boolean closed, failed;
        private volatile BrokerSocket.Upgrade upgrade;
        private boolean upgradeApplied, closeSent, aborted, disarmed, gapOwed;
        private Instant retired;
        private BrokerSocket.Channel channel;
        private final java.util.Map<Long,Binding> bindingHistory = new java.util.HashMap<>();
        private Instant authorizedUntil, sentAt;
        private Set<Long> dispatched = Set.of(), target = Set.of();
        private CompletableFuture<Void> commands;

        private Attempt(Stream stream, Instant now, MarketRoster basis, Instant until) {
            this.stream = stream;
            started = now;
            traffic = now;
            bindingHistory.putAll(basis.authorized());
            authorizedUntil = until;
        }

        private boolean retirementWritesPending() {
            return retired != null && (!disarmed || gapOwed);
        }

        private boolean compatible(MarketRoster next) {
            int additions = 0;
            for (var item : next.authorized().entrySet()) {
                var previous = bindingHistory.get(item.getKey());
                if (previous == null) additions++;
                else if (!previous.securityId().equals(item.getValue().securityId())
                        || !previous.listingId().equals(item.getValue().listingId())) return false;
            }
            return bindingHistory.size() + additions <= next.expected() * 2;
        }

        @Override public void binary(byte[] data) {
            long nanos = System.nanoTime();
            var now = clock.instant();
            traffic = now;
            long seq = frames.incrementAndGet();
            if (data.length == 1) return;
            var gate = visible.get();
            if (gate == null || gate.attempt() != this || !now.isBefore(gate.admission().usableUntil()) || failed) {
                withheld.incrementAndGet();
                return;
            }
            if (!intake.test(new Frame(gate.admission(), seq, now.truncatedTo(ChronoUnit.MICROS), nanos, data))) {
                overflow.incrementAndGet();
                MarketGateway.this.overflow.incrementAndGet();
                failed = true;
            }
        }
        @Override public void failed() { failed = true; }
        @Override public void peerClosed() { closed = true; }
        @Override public void frameTooLarge() {
            var gate = visible.get();
            if (gate != null && gate.attempt() == this) {
                // Feed a fixed invalid marker for accounting without retaining a truncated payload.
                binary(new byte[0]);
            }
        }
    }
}
