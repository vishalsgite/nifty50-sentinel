package com.zerored.sentinel.market;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import com.zerored.sentinel.market.bss.BrokerSessions;
import com.zerored.sentinel.market.bss.SessionAuthority;
import com.zerored.sentinel.market.store.MarketJournal;
import com.zerored.sentinel.market.store.MarketOutbox;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import static com.zerored.sentinel.market.MarketData.Lease;
import static com.zerored.sentinel.market.MarketData.Reason;

/** Owns the acquisition workers. The Boot composition supplies the approved scope and preflight checks. */
public final class MarketRuntime implements SmartLifecycle {
    public record Plan(Scope scope, MarketGateway.Grant grant, int maximumPending) {
        public Plan {
            if (scope == null || grant == null || maximumPending < 1) {
                throw new IllegalArgumentException("Acquisition runtime requires a qualified scope and bounded pending budget");
            }
        }
    }

    public record Status(String acquisition, String reason, MarketGateway.Health gateway, Integer pending) {
        public boolean serving() {
            return "RUNNING".equals(acquisition) && "HEALTHY".equals(reason) && gateway != null && gateway.fullCoverage();
        }
    }

    private final MarketSettings settings;
    private final Plan plan;
    private final MarketJournal journal;
    private final BrokerSessions bss;
    private final SessionAuthority authority;
    private final BrokerSocket socket;
    private final Supplier<MarketRoster> roster;
    private final MarketCalendar calendar;
    private final MarketOutbox.Sink sink;
    private final MarketMeters metrics;
    private final Runnable verifyStorage;
    private final Clock clock;
    private final UUID process = UUID.randomUUID();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final AtomicReference<Status> status = new AtomicReference<>(new Status("STARTING", "PREFLIGHT", null, null));

    private Lease lease;
    private boolean claimAttempted;
    private MarketGateway gateway;
    private MarketIntake intake;
    private ScheduledExecutorService control;
    private Thread publisher;
    private volatile boolean publishing;
    private volatile boolean running;
    private volatile MarketOutbox.Status publication = MarketOutbox.Status.IDLE;
    private Instant nextBacklogCheck = Instant.EPOCH;
    private volatile Integer pending;

    public MarketRuntime(MarketSettings settings, Plan plan, MarketJournal journal, BrokerSessions bss,
                         SessionAuthority authority, BrokerSocket socket, Supplier<MarketRoster> roster,
                         MarketCalendar calendar, MarketOutbox.Sink sink, MarketMeters metrics,
                         Runnable verifyStorage, Clock clock) {
        this.settings = settings;
        this.plan = plan;
        this.journal = journal;
        this.bss = bss;
        this.authority = authority;
        this.socket = socket;
        this.roster = roster;
        this.calendar = calendar;
        this.sink = sink;
        this.metrics = metrics;
        this.verifyStorage = verifyStorage;
        this.clock = clock;
    }

    @Override public synchronized void start() {
        if (running) return;
        if (stopping.get()) throw new IllegalStateException("Retired acquisition runtime cannot be restarted");
        try {
            verifyPreflight();
            claimAttempted = true;
            lease = journal.claim(plan.scope(), process);
            if (lease == null) throw rejected("SENTINEL_OWNER_BUSY");
            sink.prepare();
            long timeout = deadline(settings.startupTimeout());
            startPublisher();
            recoverPending(timeout);
            var buffers = settings.buffers();
            var normalizer = new MarketNormalizer(new KiteCashDecoder(buffers.maximumFrameBytes(), buffers.maximumPackets()),
                    calendar, buffers.futureClockAllowance());
            intake = new MarketIntake(journal, lease, normalizer, buffers, new MarketIntake.Witness() {
                @Override public void decoded(MarketData.Receipt row) { metrics.decoded(row); }
                @Override public void retry() { metrics.retry(); }
                @Override public void committed(MarketData.Result result, long at) {
                    metrics.committed(result, at);
                    gateway.committed(result);
                }
                @Override public void unreconciled(java.util.List<MarketData.Receipt> rows) { metrics.unreconciled(rows); }
                @Override public void unprocessedFrames(int frames) { metrics.unprocessedFrames(frames); }
            });
            gateway = new MarketGateway(lease, journal, bss, authority, socket, roster, intake::offer,
                    settings.broker(), plan.grant(), clock);
            do {
                if (stopping.get()) throw rejected("PUBLICATION_UNAVAILABLE");
                if (!clock.instant().isBefore(plan.grant().collectionEndsAt())) throw rejected("APPROVAL_WINDOW_ENDED");
                gateway.cycle();
                var current = gateway.health();
                if (current.dispatched() == 50 && current.state() == MarketGateway.State.STREAMING) {
                    status.set(new Status("RUNNING", "AWAITING_OBSERVATIONS", current, pending));
                    startControl();
                    running = true;
                    return;
                }
                Thread.sleep(25);
            } while (System.nanoTime() < timeout);
            throw rejected("SUBSCRIPTION_STARTUP_TIMEOUT");
        } catch (BrokerSessions.Unavailable denied) {
            cleanup("BSS_PREFLIGHT_UNAVAILABLE");
            throw rejected("BSS_PREFLIGHT_UNAVAILABLE");
        } catch (InterruptedException interrupted) {
            cleanup("STARTUP_INTERRUPTED");
            Thread.currentThread().interrupt();
            throw rejected("STARTUP_INTERRUPTED");
        } catch (RuntimeException failure) {
            String reason = failure instanceof Rejected known ? known.reason : "PREFLIGHT_OR_STARTUP_FAILED";
            cleanup(reason);
            throw rejected(reason);
        }
    }

    private void verifyPreflight() throws BrokerSessions.Unavailable {
        Instant at = clock.instant();
        var reference = roster.get();
        if (!at.isBefore(plan.grant().collectionEndsAt()) || reference.scope() != plan.scope()
                || !reference.validAt(at) || reference.expected() != 50 || reference.authorized().size() != 50
                || !plan.grant().referenceSource().equals(reference.source())) throw rejected("ROSTER_OR_WINDOW_UNQUALIFIED");

        verifyStorage.run();
        var metadata = bss.status();
        if (authority.status(metadata, clock.instant()) != SessionAuthority.Decision.CURRENT
                || !authority.credential(bss.credentials(metadata.session().generation()), clock.instant())
                || authority.access(clock.instant()) == null || authority.slots() < 1) throw rejected("BSS_PREFLIGHT_UNAVAILABLE");
    }

    private void recoverPending(long timeout) throws InterruptedException {
        do {
            if (stopping.get() || publication == MarketOutbox.Status.WITHHELD) {
                throw rejected("STARTUP_REPLAY_WITHHELD");
            }
            pending = journal.pendingWithin(plan.scope(), plan.maximumPending());
            if (pending < plan.maximumPending()) return;
            if (!clock.instant().isBefore(plan.grant().collectionEndsAt())) break;
            Thread.sleep(25);
        } while (System.nanoTime() < timeout);
        throw rejected("PENDING_BUDGET_EXHAUSTED");
    }

    private void startPublisher() {
        publishing = true;
        var outbox = new MarketOutbox(journal, lease, sink, settings.kafka().batchSize(), clock,
                () -> publishing && clock.instant().isBefore(plan.grant().expiresAt()),
                observation -> observation.scope() == plan.scope() && plan.grant().id().equals(observation.rightsId()), metrics);
        publisher = Thread.ofPlatform().daemon().name("sentinel-market-outbox").start(() -> publish(outbox));
    }

    private void startControl() {
        control = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("sentinel-market-control").factory());
        control.scheduleWithFixedDelay(this::cycle, 0, 25, TimeUnit.MILLISECONDS);
    }

    private void publish(MarketOutbox outbox) {
        try {
            while (publishing) {
                publication = outbox.publishOnce().status();
                if (publication == MarketOutbox.Status.FENCED) {
                    requestStop("PUBLICATION_FENCED");
                    return;
                }
                if (publication != MarketOutbox.Status.CONFIRMED) Thread.sleep(settings.kafka().pollInterval());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException unavailable) {
            requestStop("PUBLICATION_WORKER_FAILED");
        } finally {
            sink.close();
        }
    }

    private void cycle() {
        if (stopping.get()) return;
        try {
            Instant now = clock.instant();
            if (!now.isBefore(plan.grant().collectionEndsAt())) {
                requestStop("APPROVAL_WINDOW_ENDED");
                return;
            }
            if (!now.isBefore(nextBacklogCheck)) {
                pending = journal.pendingWithin(plan.scope(), plan.maximumPending());
                nextBacklogCheck = now.plus(settings.broker().pollInterval());
                if (pending >= plan.maximumPending()) {
                    requestStop("PENDING_BUDGET_EXHAUSTED");
                    return;
                }
            }
            gateway.cycle();
            var view = gateway.health();
            String reason = publication == MarketOutbox.Status.RETRY ? "PUBLICATION_RETRY"
                    : publication == MarketOutbox.Status.WITHHELD ? "PUBLICATION_WITHHELD"
                    : view.fullCoverage() ? "HEALTHY" : "COVERAGE_PENDING";
            status.set(new Status("RUNNING", reason, view, pending));
            if (view.state() == MarketGateway.State.FENCED) requestStop("GATEWAY_FENCED");
        } catch (RuntimeException failure) {
            requestStop("CONTROL_OR_STORAGE_UNAVAILABLE");
        }
    }

    private void requestStop(String reason) {
        if (!stopping.compareAndSet(false, true)) return;
        Thread.ofPlatform().daemon().name("sentinel-market-retirement").start(() -> stopWithReason(reason));
    }

    private synchronized void stopWithReason(String reason) {
        cleanup(reason);
    }

    @Override public void stop() {
        if (stopping.compareAndSet(false, true)) stopWithReason("REQUESTED_SHUTDOWN");
        else awaitStopped();
    }

    private void awaitStopped() {
        long budget = settings.buffers().drainTimeout().multipliedBy(2).plus(settings.kafka().deliveryTimeout())
                .plus(settings.broker().closeTimeout()).plus(settings.broker().requestTimeout()).toMillis();
        try {
            stopped.await(budget, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void cleanup(String reason) {
        if (stopped.getCount() == 0) return;
        try {
            retire(reason);
        } catch (RuntimeException unresolved) {
            status.set(new Status("RECOVERY_REQUIRED", reason, gateway == null ? null : gateway.health(), pending));
        } finally {
            running = false;
            stopped.countDown();
        }
    }

    private void retire(String reason) {
        stopping.set(true);
        status.set(new Status("STOPPING", reason, null, pending));
        if (control != null) control.shutdown();
        if (gateway != null) gateway.stopReceipt();
        var input = intake == null ? new MarketIntake.Drain(true, 0, 0) : intake.drain();
        boolean publicationComplete = lease == null || drainPublication();
        publishing = false;
        if (publisher != null) publisher.interrupt();
        else sink.close();
        boolean publisherStopped = awaitPublisher();
        boolean gatewayStopped;
        if (lease == null) {
            gatewayStopped = releaseUnstartedIfPresent();
        } else {
            gatewayStopped = retireGateway(input, publisherStopped);
        }
        boolean clean = input.complete() && publisherStopped && gatewayStopped && publicationComplete;
        status.set(new Status(clean ? "STOPPED" : "RECOVERY_REQUIRED", reason,
                gateway == null ? null : gateway.health(), pending));
    }

    private boolean releaseUnstartedIfPresent() {
        if (!claimAttempted) return true;
        try {
            journal.releaseUnstarted(plan.scope(), process);
            return true;
        } catch (DataAccessException | TransactionException unresolved) {
            return false;
        }
    }

    private boolean drainPublication() {
        long timeout = deadline(settings.buffers().drainTimeout());
        do {
            try {
                pending = journal.pendingWithin(plan.scope(), plan.maximumPending());
                if (pending == 0) return true;
                if (publisher == null || !publishing || !publisher.isAlive() || publication == MarketOutbox.Status.WITHHELD) {
                    return false;
                }
            } catch (DataAccessException | TransactionException unresolved) {
                return false;
            }
        } while (System.nanoTime() < timeout && pause());
        return false;
    }

    private boolean awaitPublisher() {
        if (publisher == null) return true;
        try {
            return publisher.join(settings.kafka().deliveryTimeout());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean retireGateway(MarketIntake.Drain input, boolean publisherStopped) {
        if (gateway == null) return releaseUnstartedIfPresent();
        if (!input.complete()) {
            try {
                journal.gap(lease, null, Reason.TRANSPORT_GAP,
                        input.unprocessedFrames() == 0 ? null : input.unprocessedFrames());
            } catch (DataAccessException | TransactionException unresolved) {
                // Final status reports required recovery when the gap cannot be confirmed.
            }
        }
        boolean release = input.workerTerminated() && publisherStopped;
        gateway.stop(release);
        long timeout = deadline(settings.broker().closeTimeout().plus(settings.broker().requestTimeout()));
        do {
            gateway.cycle();
            var view = gateway.health();
            if (view.state() == MarketGateway.State.STOPPED) return true;
            if (!release && view.charged() == 0) return false;
        } while (System.nanoTime() < timeout && pause());
        return false;
    }

    private static boolean pause() {
        try {
            Thread.sleep(25);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long deadline(Duration duration) { return System.nanoTime() + duration.toNanos(); }

    public Status status() { return status.get(); }
    @Override public boolean isRunning() { return running; }
    private static Rejected rejected(String reason) { return new Rejected(reason); }

    private static final class Rejected extends IllegalStateException {
        private final String reason;
        private Rejected(String reason) {
            super("Market acquisition could not start: " + reason);
            this.reason = reason;
        }
    }
}
