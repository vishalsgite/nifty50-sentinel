package com.zerored.sentinel.market.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.zerored.sentinel.reference.ReferenceFormat;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.errors.InvalidProducerEpochException;
import org.apache.kafka.common.errors.ProducerFencedException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import tools.jackson.databind.json.JsonMapper;

import static com.zerored.sentinel.market.store.MarketOutbox.*;

public final class KafkaMarketSink implements Sink {
    private static final Set<String> TLS_SECRET_KEYS = Set.of("ssl.keystore.location","ssl.keystore.password",
            "ssl.keystore.type","ssl.key.password","ssl.truststore.location","ssl.truststore.password","ssl.truststore.type",
            "ssl.keystore.key","ssl.keystore.certificate.chain","ssl.truststore.certificates","sasl.mechanism","sasl.jaas.config");

    private final String topic;
    private final Properties config;
    private final Duration deadline;
    private final JsonMapper json = ReferenceFormat.mapper();
    private KafkaProducer<String, byte[]> producer;
    private boolean initialized;
    private boolean fenced;

    public static KafkaMarketSink secured(String topic, String producerId, String bootstrap, String protocol,
                                          Path secrets, Duration request, Duration delivery) {
        if (!Set.of("SSL","SASL_SSL").contains(protocol) || bootstrap == null || bootstrap.isBlank()) {
            throw new IllegalArgumentException("Authorized Kafka transport with TLS is required");
        }
        Properties config = new Properties();
        if (secrets != null) {
            try (var in = Files.newInputStream(secrets, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = in.readNBytes(65_537);
                if (bytes.length > 65_536) throw new IllegalArgumentException("Kafka secret file exceeds its size limit");
                config.load(new java.io.ByteArrayInputStream(bytes));
            } catch (IOException | IllegalArgumentException failure) {
                throw new IllegalArgumentException("Kafka secret file could not be read");
            }
            if (!TLS_SECRET_KEYS.containsAll(config.stringPropertyNames())) {
                throw new IllegalArgumentException("Unexpected Kafka security property");
            }
        }
        config.setProperty("security.protocol",protocol);
        config.setProperty("ssl.endpoint.identification.algorithm","https");
        return new KafkaMarketSink(topic, producerId, bootstrap, config, request, delivery);
    }

    // An isolated integration fixture can use the local broker's PLAINTEXT listener.
    KafkaMarketSink(String topic, String producerId, String bootstrap, Properties transport, Duration request,
                    Duration delivery) {
        if (!topic.matches("sentinel[.][a-z0-9._-]{1,120}") || !producerId.matches("sentinel[-.][a-z0-9._-]{1,120}")) {
            throw new IllegalArgumentException("Independent Sentinel Kafka identifiers required");
        }
        this.topic = topic;
        deadline = delivery;
        config = new Properties();
        config.putAll(transport);
        config.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        config.put(ProducerConfig.CLIENT_ID_CONFIG, producerId);
        config.put(ProducerConfig.TRANSACTIONAL_ID_CONFIG, producerId);
        config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        config.put(ProducerConfig.ACKS_CONFIG, "all");
        config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, Long.toString(request.toMillis()));
        config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, Long.toString(delivery.toMillis()));
        config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, Long.toString(delivery.toMillis()));
        config.put(ProducerConfig.TRANSACTION_TIMEOUT_CONFIG, Long.toString(Math.max(10_000, delivery.toMillis() * 2)));
        config.put(ProducerConfig.LINGER_MS_CONFIG, "5");
        config.put(ProducerConfig.ENABLE_METRICS_PUSH_CONFIG, "false");
    }

    public void verifyTopic(int replicas, int minimumInSync, Duration retention) {
        var settings = new Properties();
        settings.putAll(config);
        settings.put("default.api.timeout.ms", Long.toString(deadline.toMillis()));
        var resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        boolean secured = config.containsKey("security.protocol");
        try (var admin = Admin.create(settings)) {
            var options = new DescribeTopicsOptions().includeAuthorizedOperations(secured);
            var description = admin.describeTopics(List.of(topic), options).topicNameValues().get(topic)
                    .get(deadline.toMillis(), TimeUnit.MILLISECONDS);
            var topicConfig = admin.describeConfigs(List.of(resource)).values().get(resource)
                    .get(deadline.toMillis(), TimeUnit.MILLISECONDS);
            var operations = description.authorizedOperations();
            if (secured && (operations == null || !operations.contains(AclOperation.WRITE))) throw new IllegalStateException();
            int configuredMinIsr = Integer.parseInt(topicConfig.get("min.insync.replicas").value());
            if (configuredMinIsr < minimumInSync || description.isInternal() || description.partitions().isEmpty()
                    || description.partitions().stream().anyMatch(p -> p.leader() == null
                            || p.replicas().size() < replicas || p.isr().size() < configuredMinIsr)
                    || !"delete".equals(topicConfig.get("cleanup.policy").value())) {
                throw new IllegalStateException();
            }
            long topicRetention = Long.parseLong(topicConfig.get("retention.ms").value());
            if (topicRetention <= 0 || topicRetention > retention.toMillis()) throw new IllegalStateException();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Sentinel Kafka preflight was interrupted");
        } catch (ExecutionException | TimeoutException | RuntimeException unavailable) {
            throw new IllegalStateException("Sentinel Kafka topic, retention, or replication readiness failed");
        }
    }

    @Override public void prepare() {
        if (producer == null) producer = new KafkaProducer<>(config, new StringSerializer(), new ByteArraySerializer());
        if (!initialized) {
            producer.initTransactions();
            initialized = true;
        }
    }

    @Override public List<MarketJournal.Ack> publish(List<Delivery> events) throws DeliveryFailure {
        if (fenced) throw new DeliveryFailure(null, true);
        var sent = new ArrayList<Future<RecordMetadata>>(events.size());
        UUID current = null;
        try {
            prepare();
            producer.beginTransaction();
            long end = System.nanoTime() + deadline.toNanos();
            for (var event : events) {
                current = event.id();
                var record = new ProducerRecord<>(topic, event.key().toString(), json.writeValueAsBytes(event.event()));
                record.headers().add("sentinel-observation-id", event.id().toString().getBytes(StandardCharsets.US_ASCII));
                record.headers().add("sentinel-schema-version", new byte[]{'1'});
                sent.add(producer.send(record));
            }
            var out = new ArrayList<MarketJournal.Ack>(events.size());
            for (int i = 0; i < events.size(); i++) {
                current = events.get(i).id();
                var entry = sent.get(i).get(Math.max(1,end-System.nanoTime()), TimeUnit.NANOSECONDS);
                out.add(new MarketJournal.Ack(current,entry.topic(),entry.partition(),entry.offset()));
            }
            current = null;
            producer.commitTransaction();
            return List.copyOf(out);
        } catch (ExecutionException e) {
            throw failure(e.getCause(), current);
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
            throw new DeliveryFailure(null, false);
        } catch (TimeoutException | RuntimeException e) {
            throw failure(e, current);
        }
    }

    private DeliveryFailure failure(Throwable cause, UUID current) {
        fenced = cause instanceof ProducerFencedException || cause instanceof InvalidProducerEpochException;
        boolean badRecord = cause instanceof RecordTooLargeException || cause instanceof SerializationException
                || cause instanceof tools.jackson.core.JacksonException;
        // A commit error can mean Kafka committed anyway. Retry only with the same logical observation ID.
        close();
        return new DeliveryFailure(badRecord ? current : null, fenced);
    }

    @Override public void close() {
        if (producer != null) {
            try { producer.close(Duration.ZERO); } catch (KafkaException ignored) { }
            producer = null;
            initialized = false;
        }
    }
}
