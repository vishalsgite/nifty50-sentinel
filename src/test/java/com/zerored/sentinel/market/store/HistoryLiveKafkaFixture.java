package com.zerored.sentinel.market.store;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.zerored.sentinel.market.MarketData.Lease;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

import static org.assertj.core.api.Assertions.assertThat;

/** Existing live publisher and an independent read-committed observer on an isolated broker. */
public final class HistoryLiveKafkaFixture implements AutoCloseable {
    private final String bootstrap;
    private final String topic = "sentinel.snt03.overlap." + UUID.randomUUID();
    private final KafkaMarketSink sink;
    private final MarketOutbox publisher;
    private final AtomicBoolean stop = new AtomicBoolean();
    private final AtomicInteger confirmed = new AtomicInteger();
    private final java.util.concurrent.ExecutorService thread = Executors.newSingleThreadExecutor();
    private Future<?> task;

    public HistoryLiveKafkaFixture(String bootstrap, MarketJournal journal, Lease lease) throws Exception {
        if (!ReferenceFormat.matches(bootstrap,"127[.]0[.]0[.]1:[0-9]{4,5}")) {
            throw new IllegalArgumentException("Dedicated loopback Kafka fixture required");
        }
        this.bootstrap = bootstrap;
        try (var admin = Admin.create(Map.of("bootstrap.servers",bootstrap))) {
            admin.createTopics(List.of(new NewTopic(topic,1,(short)1))).all().get(12,TimeUnit.SECONDS);
        }
        sink = new KafkaMarketSink(topic,"sentinel-snt03-" + UUID.randomUUID(),bootstrap,new Properties(),
                Duration.ofSeconds(3),Duration.ofSeconds(8));
        sink.prepare();
        publisher = new MarketOutbox(journal,lease,sink,64,Clock.systemUTC(),() -> true,new MarketOutbox.Witness() {});
    }

    public void start() {
        task = thread.submit(() -> {
            while (!stop.get()) {
                confirmed.addAndGet(publisher.publishOnce().acknowledged());
                try { Thread.sleep(10); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            }
        });
    }

    public int confirmed() { return confirmed.get(); }

    public void awaitConfirmed(int count) throws Exception {
        long timeout=System.nanoTime()+Duration.ofSeconds(15).toNanos();
        while (confirmed.get() < count && !task.isDone() && System.nanoTime()<timeout) Thread.sleep(20);
        assertThat(confirmed.get()).isEqualTo(count);
    }

    public Set<UUID> independentlyObserved(int expected) {
        var properties = new Properties();
        properties.put("bootstrap.servers",bootstrap);
        properties.put("isolation.level","read_committed");
        properties.put("enable.auto.commit","false");
        properties.put("group.id","sentinel-snt03-observer-" + UUID.randomUUID());
        var ids = new HashSet<UUID>();
        try (var reader = new KafkaConsumer<>(properties,new StringDeserializer(),new ByteArrayDeserializer())) {
            var partition = new TopicPartition(topic,0);
            reader.assign(List.of(partition));
            reader.seekToBeginning(List.of(partition));
            long cutoff = System.nanoTime()+Duration.ofSeconds(12).toNanos();
            int physical = 0;
            long end = reader.endOffsets(Set.of(partition)).get(partition);
            while ((ids.size() < expected || reader.position(partition) < end) && System.nanoTime() < cutoff) {
                for (var record : reader.poll(Duration.ofMillis(80))) {
                    physical++;
                    var header = record.headers().lastHeader("sentinel-observation-id");
                    ids.add(UUID.fromString(new String(header.value(),java.nio.charset.StandardCharsets.US_ASCII)));
                }
            }
            assertThat(ids).hasSize(expected);
            assertThat(physical).isEqualTo(expected);
            assertThat(reader.position(partition)).isEqualTo(end);
        }
        return Set.copyOf(ids);
    }

    @Override public void close() {
        stop.set(true);
        thread.shutdown();
        try {
            if (task != null) task.get(12,TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            thread.shutdownNow();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failed) {
            thread.shutdownNow();
            throw new IllegalStateException("Live fixture publisher failed",failed);
        } finally {
            sink.close();
        }
    }
}
