package com.zerored.sentinel.forecast;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.zerored.sentinel.config.SentinelSettings;
import io.micrometer.core.instrument.MeterRegistry;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(prefix="sentinel.forecast.outbound",name="enabled",havingValue="true")
final class LanePublisher {
    private static final String PREFIX="sentinel.forecast.outbound.";
    private final java.util.concurrent.ScheduledExecutorService executor;
    final LaneOutbox outbox;
    private final LaneCipher cipher;
    private final Properties settings;
    private final String topic;
    private final long waitMillis;
    private final MeterRegistry metrics;
    private KafkaProducer<String,byte[]> producer;

    LanePublisher(Environment env, SentinelSettings sentinel,JdbcTemplate jdbc, PlatformTransactionManager manager,
                  ObjectMapper json,MeterRegistry metrics) throws IOException {
        this.metrics=metrics;
        require(env.getProperty("sentinel.forecast.enabled",Boolean.class,false));
        require(Set.of("127.0.0.1","::1").contains(env.getProperty("server.address","127.0.0.1")));
        for (String property:Set.of("sentinel.provider.live-enabled","sentinel.bss.enabled","sentinel.messaging.enabled",
                "sentinel.acquisition.enabled","sentinel.gmie.enabled")) require(!env.getProperty(property,Boolean.class,false));
        topic=env.getRequiredProperty(PREFIX+"topic");
        String recipient=env.getRequiredProperty(PREFIX+"recipient");
        require(topic.matches("sentinel[.]fixture[.]lane-c[.][a-z0-9-]{6,48}") && recipient.matches("fixture-[a-z0-9-]{3,48}"));
        String bootstrap=env.getRequiredProperty(PREFIX+"bootstrap");
        require(bootstrap.matches("127[.]0[.]0[.]1:[0-9]{1,5}"));
        String security=env.getProperty(PREFIX+"security","SSL");
        require("SSL".equals(security) || ("PLAINTEXT".equals(security) && env.getProperty(PREFIX+"allow-plaintext",Boolean.class,false)));
        waitMillis=bound(env,"deadline-ms",3000,1000,10000);
        settings=new Properties();
        if ("SSL".equals(security)) {
            try(var stream=Files.newInputStream(Path.of(env.getRequiredProperty(PREFIX+"tls-properties")))) {
                byte[] data=stream.readNBytes(65_537);
                require(data.length<=65_536);
                settings.load(new java.io.ByteArrayInputStream(data));
            }
            require(Set.of("ssl.truststore.location","ssl.truststore.password","ssl.truststore.type",
                    "ssl.keystore.location","ssl.keystore.password","ssl.keystore.type","ssl.key.password")
                    .containsAll(settings.stringPropertyNames()));
            settings.setProperty("ssl.endpoint.identification.algorithm","https");
        }
        settings.setProperty("bootstrap.servers",bootstrap);
        settings.setProperty("security.protocol",security);
        settings.setProperty("transactional.id",topic+"."+recipient);
        settings.setProperty("enable.idempotence","true");
        settings.setProperty("acks","all");
        settings.setProperty("enable.metrics.push","false");
        settings.setProperty("max.block.ms",Long.toString(waitMillis));
        settings.setProperty("request.timeout.ms",Long.toString(waitMillis));
        settings.setProperty("delivery.timeout.ms",Long.toString(waitMillis+500));
        settings.setProperty("transaction.timeout.ms",Long.toString(Math.max(10000,waitMillis*3)));
        cipher=new LaneCipher(json,topic,recipient,Path.of(env.getRequiredProperty(PREFIX+"recipient-key-file")));
        var tx=new TransactionTemplate(manager);
        tx.setTimeout((int)(waitMillis*3/1000+4));
        outbox=new LaneOutbox(jdbc,tx,json,sentinel.storage().schema(),topic,recipient,cipher.keyId(),
                OffsetDateTime.parse(env.getRequiredProperty(PREFIX+"recipient-expires-at")),bound(env,"backlog",64,2,256),
                bound(env,"attempts",8,1,32),waitMillis);
        executor=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("sentinel-lane-c").factory());
        metrics.gauge("sentinel.forecast.lane.backlog",outbox,v -> {
            try { return v.pending(); } catch (RuntimeException unavailable) { return Double.NaN; }
        });
        if (env.getProperty(PREFIX+"publish",Boolean.class,true)) {
            executor.scheduleWithFixedDelay(this::tick,0,bound(env,"poll-ms",100,25,2000),TimeUnit.MILLISECONDS);
        }
    }

    private static int bound(Environment env,String key,int fallback,int min,int max) {
        int value=env.getProperty(PREFIX+key,Integer.class,fallback);
        require(value>=min && value<=max);
        return value;
    }

    private void tick() {
        LaneOutbox.Claim claim=null;
        try {
            outbox.reconcile();
            claim=outbox.claim();
            if (claim!=null) {
                long start=System.nanoTime();
                outbox.deliver(claim,this::send);
                metrics.timer("sentinel.forecast.lane.delivery").record(System.nanoTime()-start,TimeUnit.NANOSECONDS);
            }
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException failure) {
            metrics.counter("sentinel.forecast.lane.storage.unavailable").increment();
        } catch (RuntimeException failure) {
            closeProducer();
            metrics.counter("sentinel.forecast.lane.transport.failure").increment();
            if (claim!=null) {
                try { outbox.retry(claim); }
                catch (RuntimeException storageUnavailable) { /* Durable lease controls recovery. */ }
            }
        }
    }

    private RecordMetadata send(String key,JsonNode event) {
        try {
            if (producer==null) {
                producer=new KafkaProducer<>(settings,new StringSerializer(),new ByteArraySerializer());
                producer.initTransactions();
            }
            producer.beginTransaction();
            RecordMetadata metadata=producer.send(new ProducerRecord<>(topic,key,cipher.seal(event)))
                    .get(waitMillis,TimeUnit.MILLISECONDS);
            producer.commitTransaction();
            return metadata;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("LANE_PUBLISH_INTERRUPTED");
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException | RuntimeException failure) {
            throw new IllegalStateException("LANE_PUBLISH_UNCONFIRMED");
        }
    }

    private synchronized void closeProducer() {
        if (producer!=null) {
            try { producer.close(Duration.ZERO); }
            finally { producer=null; }
        }
    }

    @PreDestroy void close() {
        executor.shutdownNow();
        closeProducer();
    }
}
