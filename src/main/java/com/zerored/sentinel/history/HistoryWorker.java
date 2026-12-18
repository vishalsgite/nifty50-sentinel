package com.zerored.sentinel.history;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.zerored.sentinel.history.History.*;

final class HistoryWorker implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(HistoryWorker.class);
    private final HistoryStore store;
    private final HistoryProvider provider;
    private final HistorySettings settings;
    private final ScheduledThreadPoolExecutor executor;

    HistoryWorker(HistoryStore store, HistoryProvider provider, HistorySettings settings) {
        this.store = store;
        this.provider = provider;
        this.settings = settings;
        this.executor = new ScheduledThreadPoolExecutor(settings.workers(), Thread.ofPlatform().name("sentinel-history-", 1).factory());
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    void start() {
        executor.scheduleWithFixedDelay(this::purge, 1, 60, TimeUnit.SECONDS);
        for (int i = 0; i < settings.workers(); i++) {
            executor.scheduleWithFixedDelay(this::poll, settings.pollDelay().toMillis() * i,
                    settings.pollDelay().toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    private void purge() {
        try {
            store.purgeExpired(2_000);
        } catch (RuntimeException failure) {
            LOG.warn("Historical retention sweep could not finish ({})",failure.getClass().getSimpleName());
        }
    }

    private void poll() {
        try {
            runOnce();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            // The committed claim ages out. SQL and HTTP details can contain protected data.
            LOG.warn("Historical worker could not finish a checkpoint ({})", failure.getClass().getSimpleName());
        }
    }

    boolean runOnce() throws InterruptedException {
        store.witness();
        var claim = store.claim(settings.lease());
        if (claim == null) return false;
        Instant start = store.databaseNow();
        if (!start.isBefore(settings.fixtureExpiresAt())) {
            terminal(claim, Disposition.RETENTION_EXPIRED, start, "RIGHT_EXPIRED");
        } else if (claim.attempt() > settings.attempts()) {
            terminal(claim, Disposition.PROVIDER_ERROR, start, "LEASE_ATTEMPTS_EXHAUSTED");
        } else if (!store.active(claim)) {
            store.retry(claim, "NO_ACTIVE_OWNER", Duration.ZERO, true);
        } else if (!store.permit(claim.window().provider(), settings.requestsPerSecond())) {
            store.retry(claim, "BUDGET_WAIT", settings.pollDelay(), true);
        } else {
            try {
                var batch = provider.fetch(claim.window());
                Instant received = store.databaseNow();
                var assessment = HistoryAssessment.assess(claim.window(), batch, received);
                persist(claim,batch,assessment,received);
            } catch (HistoryProvider.Failure failure) {
                failed(claim, failure);
            } catch (InterruptedException interrupted) {
                store.retry(claim, "WORKER_STOPPED", Duration.ZERO, false);
                throw interrupted;
            }
        }
        store.witness();
        return true;
    }

    private void persist(HistoryStore.Claim claim,Batch batch,Assessment assessment,Instant received)
            throws InterruptedException {
        try {
            store.finish(claim,batch,assessment,received,retainUntil(received),null);
        } catch (org.springframework.dao.TransientDataAccessException transientFailure) {
            if (!rolledBackConcurrency(transientFailure)) throw transientFailure;
            Thread.sleep(retryDelay(1,Duration.ZERO));
            store.finish(claim,batch,assessment,received,retainUntil(received),null);
        }
    }

    private static boolean rolledBackConcurrency(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql
                    && ("40P01".equals(sql.getSQLState()) || "40001".equals(sql.getSQLState()))) return true;
        }
        return false;
    }

    private void failed(HistoryStore.Claim claim, HistoryProvider.Failure failure) {
        Duration delay = retryDelay(claim.attempt(), failure.retryAfter());
        // The shared cool-down applies even when this window exhausted its own retries.
        if (failure.error() == HistoryProvider.Error.RATE_LIMITED) store.cooldown(claim.window().provider(), delay);
        boolean unavailable = failure.error() == HistoryProvider.Error.UNAVAILABLE;
        if (unavailable || failure.error() == HistoryProvider.Error.INVALID_RESPONSE || claim.attempt() >= settings.attempts()) {
            terminal(claim, unavailable ? Disposition.UNAVAILABLE : Disposition.PROVIDER_ERROR,
                    store.databaseNow(), failure.error().name());
        } else {
            store.retry(claim, failure.error().name(), delay, false);
        }
    }

    static Duration retryDelay(int attempt, Duration retryAfter) {
        long base = Math.min(30_000L, 250L << Math.min(10, Math.max(0, attempt - 1)));
        Duration jittered = Duration.ofMillis(base + ThreadLocalRandom.current().nextLong(base / 2 + 1));
        return retryAfter.compareTo(jittered) > 0 ? retryAfter : jittered;
    }

    private void terminal(HistoryStore.Claim claim, Disposition disposition, Instant when, String reason) {
        var slots = claim.window().slots().stream().map(Slot::stamp).toList();
        var assessment = new Assessment(disposition, List.of(), slots, List.of(), 0, 0, 0);
        store.finish(claim, null, assessment, when, retainUntil(when), reason);
    }

    private Instant retainUntil(Instant received) {
        var until = received.plus(settings.retention());
        return until.isBefore(settings.fixtureExpiresAt()) ? until : settings.fixtureExpiresAt();
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(settings.timeout().plusSeconds(15).toMillis(), TimeUnit.MILLISECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            provider.close();
        }
    }
}
