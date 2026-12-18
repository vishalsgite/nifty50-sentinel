package com.zerored.sentinel.market;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.market.store.MarketJournal;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static com.zerored.sentinel.market.MarketData.Lease;
import static com.zerored.sentinel.market.MarketData.Receipt;
import static com.zerored.sentinel.market.MarketData.Stream;
import static com.zerored.sentinel.market.MarketNormalizer.Admission;
import static com.zerored.sentinel.market.MarketNormalizer.Frame;
import static com.zerored.sentinel.market.WireFixture.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MarketIntakeShutdownTest {
    @Test
    void stoppedWriterAccountsForFramesItCouldNotDecode() throws InterruptedException {
        Instant now = Instant.parse("2026-12-18T04:00:00Z");
        var roster = roster(now);
        var lease = new Lease(Scope.SYNTHETIC, UUID.randomUUID(), 1);
        var stream = new Stream(lease, 1, 1, UUID.randomUUID());
        var permit = new Admission(stream, roster, roster.authorized().keySet(), now.plusSeconds(60),
                "fixture", now.plusSeconds(60), Duration.ofMinutes(1), true);
        var parser = new MarketNormalizer(new KiteCashDecoder(4096, 16), calendar(roster, now), Duration.ofSeconds(2));
        var journal = mock(MarketJournal.class);
        when(journal.admit(eq(lease), anyList(), any(Duration.class)))
                .thenThrow(new DataAccessResourceFailureException("fixture storage outage"));
        var retry = new CountDownLatch(1);
        var reported = new CountDownLatch(1);
        var abandoned = new java.util.concurrent.atomic.AtomicInteger();
        var limits = new MarketSettings.Buffers(4096, 16, 8, 1, Duration.ofMillis(5),
                Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofMillis(500));
        var witness = new MarketIntake.Witness() {
            @Override public void retry() { retry.countDown(); }
            @Override public void unreconciled(List<Receipt> entries) { reported.countDown(); }
            @Override public void unprocessedFrames(int frames) { abandoned.set(frames); }
        };
        try (var intake = new MarketIntake(journal, lease, parser, limits, witness)) {
            for (int i = 1; i <= 4; i++) {
                var bytes = frame(packet(token(i), now.getEpochSecond(), now.getEpochSecond(), 12500, 5, 90, 4, 5, 0));
                assertThat(intake.offer(new Frame(permit, i, now, System.nanoTime(), bytes))).isTrue();
            }
            assertThat(retry.await(2, TimeUnit.SECONDS)).isTrue();
            intake.close();

            assertThat(reported.await(2, TimeUnit.SECONDS)).isTrue();
            long until = System.nanoTime() + Duration.ofSeconds(1).toNanos();
            while (!intake.drainStatus().workerTerminated() && System.nanoTime() < until) Thread.sleep(10);
            assertThat(intake.backlog()).isZero();
            assertThat(abandoned.get()).isEqualTo(3);
            assertThat(intake.drainStatus()).isEqualTo(new MarketIntake.Drain(true, 3, 1));
        }
    }
}
