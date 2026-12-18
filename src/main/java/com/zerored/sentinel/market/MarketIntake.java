package com.zerored.sentinel.market;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.zerored.sentinel.market.store.MarketJournal;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.TransactionException;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.MarketNormalizer.Frame;

public final class MarketIntake implements AutoCloseable {
    public interface Witness {
        default void decoded(Receipt receipt) {}
        default void beforeCommit(List<Receipt> batch, long nanos) {}
        default void committed(Result receipt, long commitNanos) {}
        default void retry() {}
        default void unreconciled(List<Receipt> receipts) {}
        default void unprocessedFrames(int frames) {}
    }

    public record Drain(boolean workerTerminated, long unprocessedFrames, long unverifiedReceipts) {
        public boolean complete() {
            return workerTerminated && unprocessedFrames == 0 && unverifiedReceipts == 0;
        }
    }

    private final MarketJournal journal;
    private final Lease lease;
    private final MarketNormalizer parser;
    private final MarketSettings.Buffers settings;
    private final Witness witness;
    private final ArrayBlockingQueue<Frame> queue;
    private final AtomicLong peak = new AtomicLong();
    private final AtomicLong unverified = new AtomicLong();
    private volatile int unprocessed;
    private final Thread worker;
    private volatile boolean accepting = true;
    private volatile int inFlight;

    public MarketIntake(MarketJournal journal, Lease lease, MarketNormalizer parser, MarketSettings.Buffers settings,
                        Witness witness) {
        this.journal = journal;
        this.lease = lease;
        this.parser = parser;
        this.settings = settings;
        this.witness = witness;
        queue = new ArrayBlockingQueue<>(settings.queueFrames());
        worker = Thread.ofPlatform().daemon().name("sentinel-market-intake").start(this::run);
    }

    public synchronized boolean offer(Frame frame) {
        if (!accepting || !frame.admission().stream().lease().equals(lease) || !queue.offer(frame)) return false;
        peak.accumulateAndGet(queue.size(), Math::max);
        return true;
    }

    public int backlog() { return queue.size() + inFlight; }
    public long peakQueuedFrames() { return peak.get(); }

    private void run() {
        var batch = new ArrayList<Receipt>();
        try {
            while (accepting || !queue.isEmpty() || !batch.isEmpty()) {
                if (batch.isEmpty()) fill(batch);
                if (batch.isEmpty()) continue;
                inFlight = batch.size();
                try {
                    witness.beforeCommit(batch,System.nanoTime());
                    List<Result> results = journal.admit(lease, batch, settings.duplicateWindow());
                    long committed = System.nanoTime();
                    results.forEach(r -> witness.committed(r, committed));
                    batch.clear();
                    inFlight = 0;
                } catch (DataAccessException | TransactionException failure) {
                    if (retryable(failure)) {
                        witness.retry();
                        Thread.sleep(Duration.ofMillis(100));
                    } else {
                        reportUnverified(batch);
                        try {
                            journal.gap(lease, null, Reason.TRANSPORT_GAP,
                                    batch.stream().map(r -> r.delivery().frame()).distinct().count());
                        } catch (DataAccessException | TransactionException unavailable) { }
                        batch.clear();
                        inFlight = 0;
                    }
                }
            }
        } catch (InterruptedException cancelled) {
            reportUnverified(batch);
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                accepting = false;
                unprocessed = queue.size();
                queue.clear();
                inFlight = 0;
            }
            if (unprocessed > 0) witness.unprocessedFrames(unprocessed);
        }
    }

    private void reportUnverified(List<Receipt> batch) {
        if (batch.isEmpty()) return;
        unverified.addAndGet(batch.size());
        witness.unreconciled(List.copyOf(batch));
    }

    private void fill(List<Receipt> batch) throws InterruptedException {
        Frame frame = queue.poll(25,TimeUnit.MILLISECONDS);
        if (frame == null) return;
        inFlight = 1;
        long end = System.nanoTime() + settings.batchDwell().toNanos();
        do {
            var decoded = parser.normalize(frame);
            decoded.forEach(witness::decoded);
            batch.addAll(decoded);
            long remaining = end - System.nanoTime();
            if (batch.size() >= settings.batchObservations() || remaining <= 0) break;
            frame = queue.poll(remaining,TimeUnit.NANOSECONDS);
        } while (frame != null);
        inFlight = batch.size();
    }

    public static boolean retryable(Throwable failure) {
        for (Throwable t = failure; t != null && t.getCause() != t; t = t.getCause()) {
            if (t instanceof TransientDataAccessException || t instanceof RecoverableDataAccessException
                    || t instanceof DataAccessResourceFailureException) return true;
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                var state = sql.getSQLState();
                if (state.startsWith("08") || state.startsWith("40") || state.startsWith("53")
                        || state.startsWith("57") || state.equals("55P03")) return true;
            }
        }
        return false;
    }

    public Drain drainStatus() { return new Drain(!worker.isAlive(), unprocessed, unverified.get()); }

    public Drain drain() {
        synchronized (this) { accepting = false; }
        try {
            if (!worker.join(settings.drainTimeout())) worker.interrupt();
        } catch (InterruptedException interrupted) {
            worker.interrupt();
            Thread.currentThread().interrupt();
        }
        return drainStatus();
    }

    @Override public void close() { drain(); }
}
