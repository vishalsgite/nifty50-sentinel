package com.zerored.sentinel.market;

import java.util.List;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.market.store.MarketOutbox;
import io.micrometer.core.instrument.MeterRegistry;

import static com.zerored.sentinel.market.MarketData.*;

public final class MarketMeters implements MarketIntake.Witness, MarketOutbox.Witness {
    private final MeterRegistry meters;

    public MarketMeters(MeterRegistry meters) { this.meters = meters; }

    @Override public void decoded(Receipt row) {
        meters.counter("sentinel.market.receipt.decoded").increment();
        meters.timer("sentinel.market.latency", "stage", "intake_wait")
                .record(row.normalizationStartNanos() - row.ingressNanos(), TimeUnit.NANOSECONDS);
        meters.timer("sentinel.market.latency", "stage", "normalize")
                .record(row.decodedNanos() - row.normalizationStartNanos(), TimeUnit.NANOSECONDS);
    }

    @Override public void committed(Result result, long committedNanos) {
        meters.counter("sentinel.market.receipt", "disposition",
                result.disposition().name().toLowerCase(java.util.Locale.ROOT)).increment();
        meters.timer("sentinel.market.latency", "stage", "postgres")
                .record(committedNanos - result.receipt().ingressNanos(), TimeUnit.NANOSECONDS);
    }

    @Override public void retry() { meters.counter("sentinel.market.ingest.retry").increment(); }

    @Override public void unreconciled(List<Receipt> rows) {
        meters.counter("sentinel.market.ingest.unreconciled").increment(rows.size());
    }

    @Override public void unprocessedFrames(int frames) {
        meters.counter("sentinel.market.intake.unprocessed.frames").increment(frames);
    }

    @Override public void kafkaAcknowledged(List<MarketOutbox.Delivery> events, long nanos) {
        meters.counter("sentinel.market.kafka.acknowledged").increment(events.size());
    }

    @Override public void fullyVisible(List<MarketOutbox.Delivery> events, long nanos) {
        meters.counter("sentinel.market.cross_system.visible").increment(events.size());
    }
}
