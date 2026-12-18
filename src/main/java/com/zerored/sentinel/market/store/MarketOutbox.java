package com.zerored.sentinel.market.store;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import com.zerored.sentinel.market.MarketData.Event;
import com.zerored.sentinel.market.MarketData.Observation;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import static com.zerored.sentinel.market.MarketData.Lease;
import static com.zerored.sentinel.market.MarketData.Reason;

public final class MarketOutbox {
    public record Delivery(UUID id, UUID key, Event event) {}
    public enum Status { IDLE, CONFIRMED, RETRY, FENCED, QUARANTINED, WITHHELD }
    public record Outcome(Status status, int acknowledged) {}

    public interface Sink extends AutoCloseable {
        default void prepare() {}
        List<MarketJournal.Ack> publish(List<Delivery> events) throws DeliveryFailure;
        @Override void close();
    }

    public static final class DeliveryFailure extends Exception {
        private final UUID terminalId;
        private final boolean fenced;
        public DeliveryFailure(UUID terminalId, boolean fenced) {
            super("Market publication did not complete");
            this.terminalId = terminalId;
            this.fenced = fenced;
        }
        public UUID terminalId() { return terminalId; }
        public boolean fenced() { return fenced; }
    }

    /** Package, recovery and performance fixtures observe the two separate publication acknowledgements. */
    public interface Witness {
        default void kafkaAcknowledged(List<Delivery> events, long nanos) {}
        default void fullyVisible(List<Delivery> events, long nanos) {}
    }

    private final MarketJournal journal;
    private final Lease lease;
    private final Sink sink;
    private final int size;
    private final Clock clock;
    private final BooleanSupplier mayPublish;
    private final Predicate<Observation> permittedObservation;
    private final Witness witness;

    public MarketOutbox(MarketJournal journal, Lease lease, Sink sink, int size, Clock clock,
                        BooleanSupplier mayPublish, Witness witness) {
        this(journal, lease, sink, size, clock, mayPublish, observation -> true, witness);
    }

    public MarketOutbox(MarketJournal journal, Lease lease, Sink sink, int size, Clock clock,
                        BooleanSupplier mayPublish, Predicate<Observation> permittedObservation, Witness witness) {
        this.journal = journal;
        this.lease = lease;
        this.sink = sink;
        this.size = size;
        this.clock = clock;
        this.mayPublish = mayPublish;
        this.permittedObservation = permittedObservation;
        this.witness = witness;
    }

    public Outcome publishOnce() {
        if (!mayPublish.getAsBoolean()) return new Outcome(Status.WITHHELD, 0);
        try {
            if (!journal.owns(lease)) return new Outcome(Status.FENCED, 0);
            var rows = journal.pending(lease, size);
            if (rows.isEmpty()) return new Outcome(Status.IDLE, 0);
            Instant now = clock.instant();
            var batch = new ArrayList<Delivery>();
            for (var row : rows) {
                if (!now.isBefore(row.retainUntil())) {
                    journal.terminal(lease, row.id(), Reason.EXPIRED_RIGHTS);
                } else {
                    if (!permittedObservation.test(row.observation())) return new Outcome(Status.WITHHELD, 0);
                    batch.add(new Delivery(row.id(), row.key(), new Event(1, row.observation(), row.durableSeenAt())));
                }
            }
            if (batch.isEmpty()) return new Outcome(Status.QUARANTINED, 0);
            if (!mayPublish.getAsBoolean() || !journal.owns(lease)) return new Outcome(Status.WITHHELD, 0);
            try {
                var acknowledgements = sink.publish(batch);
                if (!acknowledgements.stream().map(MarketJournal.Ack::id).toList()
                        .equals(batch.stream().map(Delivery::id).toList())) return new Outcome(Status.RETRY, 0);
                witness.kafkaAcknowledged(batch, System.nanoTime());
                if (!journal.acknowledge(lease, acknowledgements, clock.instant())) return new Outcome(Status.FENCED, 0);
                witness.fullyVisible(batch, System.nanoTime());
                return new Outcome(Status.CONFIRMED, batch.size());
            } catch (DeliveryFailure unavailable) {
                if (unavailable.fenced()) return new Outcome(Status.FENCED, 0);
                if (unavailable.terminalId() != null
                        && batch.stream().anyMatch(e -> e.id().equals(unavailable.terminalId()))) {
                    journal.terminal(lease, unavailable.terminalId(), Reason.PUBLISH_RECORD_REJECTED);
                    return new Outcome(Status.QUARANTINED, 0);
                }
                return new Outcome(Status.RETRY, 0);
            }
        } catch (DataAccessException | TransactionException unavailable) {
            return new Outcome(Status.RETRY, 0);
        }
    }
}
