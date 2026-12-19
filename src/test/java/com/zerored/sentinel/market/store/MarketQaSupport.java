package com.zerored.sentinel.market.store;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.*;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.reference.importing.LocalReferenceImport;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.MarketNormalizer.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static org.assertj.core.api.Assertions.*;

final class MarketQaSupport implements AutoCloseable {
    static final Clock CLOCK = Clock.systemUTC();
    final String schema;
    final ConfigurableApplicationContext context;
    final MarketJournal journal;
    final JdbcTemplate jdbc;
    final CandleRevisions bars;
    MarketRoster roster;
    Lease lease;
    Stream stream;
    Admission admission;
    long nextFrame;

    MarketQaSupport(Path files) throws Exception {
        schema = "sentinel_snt02_" + UUID.randomUUID().toString().replace("-","");
        context = start(schema, files);
        journal = context.getBean(MarketJournal.class);
        jdbc = context.getBean(JdbcTemplate.class);
        bars = context.getBean(CandleRevisions.class);
        installReference(files);
        lease = journal.claim(Scope.SYNTHETIC, UUID.randomUUID());
        stream = journal.open(lease, 1, 6, UUID.randomUUID(), now().plusSeconds(900));
        admission = new Admission(stream, roster, roster.authorized().keySet(), now().plusSeconds(890),
                "synthetic-rights",now().plusSeconds(3600),Duration.ofHours(1),true);
        assertThat(stream).isNotNull();
    }

    static ConfigurableApplicationContext start(String schema, Path files) {
        return start(schema, files, Map.of(), context -> {});
    }

    static ConfigurableApplicationContext start(String schema, Path files, Map<String,Object> settings,
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.support.GenericApplicationContext>
                    fixture) {
        return start(schema,files,settings,fixture,WebApplicationType.NONE);
    }

    static ConfigurableApplicationContext start(String schema, Path files, Map<String,Object> settings,
            org.springframework.context.ApplicationContextInitializer<org.springframework.context.support.GenericApplicationContext>
                    fixture, WebApplicationType webType) {
        String url = System.getenv("SENTINEL_IT_DB_URL");
        if (url == null || !url.matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{2,5}/sentinel_it_[a-f0-9]{12}")
                || !schema.matches("sentinel_snt02_[a-f0-9]{32}")) {
            throw new IllegalStateException("Use the dedicated loopback SNT-02 integration resources");
        }
        var properties = new HashMap<String,Object>();
        properties.put("spring.datasource.url",url);
        properties.put("spring.datasource.username",System.getenv("SENTINEL_IT_DB_USER"));
        properties.put("spring.datasource.password",System.getenv("SENTINEL_IT_DB_PASSWORD"));
        properties.put("spring.datasource.hikari.connection-init-sql","SET deadlock_timeout = '65ms'");
        if (Boolean.getBoolean("sentinel.fixture.dependency-pause")) {
            properties.put("spring.datasource.hikari.data-source-properties.socketTimeout","2");
            properties.put("spring.datasource.hikari.connection-timeout","1000");
            properties.put("spring.datasource.hikari.validation-timeout","500");
        }
        properties.put("sentinel.storage.database",url.substring(url.lastIndexOf('/')+1));
        properties.put("sentinel.storage.schema",schema);
        properties.put("sentinel.installation-id","sentinel-snt02-fixture");
        properties.put("sentinel.imports.root",files.toString());
        properties.put("spring.main.banner-mode","off");
        properties.put("logging.level.root","WARN");
        properties.putAll(settings);
        var app = new SpringApplication(SentinelApplication.class);
        app.setAdditionalProfiles("integration");
        app.setWebApplicationType(webType);
        app.addInitializers(c -> c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("owned-market-fixture",properties)));
        app.addInitializers(fixture);
        return app.run();
    }

    private void installReference(Path files) throws Exception {
        var json = ReferenceFormat.mapper();
        var raw = (ObjectNode) json.readTree(Files.readAllBytes(Path.of("fixtures/reference/synthetic-50-v1.json")));
        Instant observation = now().minus(2, ChronoUnit.DAYS);
        var manifest = (ObjectNode)raw.get("manifest");
        manifest.put("observedThrough",observation.toString()).put("publishedThrough",observation.toString());
        var slice = (ObjectNode)raw.path("slices").get(0);
        slice.put("effectiveFrom",observation.plusSeconds(3600).toString());
        ((ObjectNode)slice.get("weights")).put("observedThrough",observation.toString())
                .put("publishedThrough",observation.toString());
        ((ArrayNode)raw.get("actions")).removeAll();
        var members = (ArrayNode)slice.get("members");
        for (int i=0;i<members.size();i++) {
            var mapping = (ObjectNode)members.path(i).path("primaryListing").path("mappings").get(0);
            mapping.put("token",Long.toUnsignedString(token(i)));
        }
        byte[] bytes = json.writeValueAsBytes(raw);
        Path input = files.resolve("snt02-50-cash.json");
        Files.write(input,bytes);
        String checksum = digest(bytes);
        var outcome = context.getBean(LocalReferenceImport.class).run(input.getFileName().toString(),checksum);
        assertThat(outcome.disposition().name()).describedAs("%s",outcome.issues()).isEqualTo("ACCEPTED");
        var reference = context.getBean(ReferenceQueryService.class);
        var at = reference.cut(Scope.SYNTHETIC,null,null);
        var settings = context.getBean(SentinelSettings.class).reference();
        roster = MarketRoster.resolve(reference.universe(at),settings);
        assertThat(roster.authorized()).hasSize(50);
        assertThat(roster.coveredWeight(roster.authorized().keySet())).isEqualByComparingTo("1");
    }

    Receipt input(MarketNormalizer normalizer, byte[] packet) {
        return normalizer.normalize(new Frame(admission,++nextFrame,now(),System.nanoTime(),frame(packet))).getFirst();
    }

    MarketNormalizer normalizer() {
        return new MarketNormalizer(new KiteCashDecoder(65_536,250),calendar(roster,now()),Duration.ofSeconds(2));
    }

    List<Result> admit(Receipt... receipts) { return journal.admit(lease,List.of(receipts),Duration.ofSeconds(3)); }
    String table(String name) { return schema + "." + name; }
    // Preserve the sampled DB cutoff even if the host clock trails the fixture container.
    static Instant witnessedCut(com.zerored.sentinel.intelligence.gmie.GmieProgress progress) {
        Instant sampled=progress.now();
        long lead=java.time.temporal.ChronoUnit.MICROS.between(now(),sampled);
        if (lead>0) System.out.println("Synthetic DB ahead of host at receipt (us) "+lead);
        long deadline=System.nanoTime()+1_000_000_000L;
        while (now().isBefore(sampled)) {
            if (System.nanoTime()>=deadline) throw new IllegalStateException("Fixture clocks diverged");
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        return sampled;
    }

    static Instant now() { return CLOCK.instant().truncatedTo(ChronoUnit.MICROS); }

    static String bootstrap() {
        String value = System.getenv("SENTINEL_SNT02_KAFKA");
        if (value == null || !value.matches("127[.]0[.]0[.]1:[0-9]{2,5}")) {
            throw new IllegalStateException("A disposable loopback Kafka broker is required");
        }
        return value;
    }

    static String newTopic(String label) throws Exception {
        return newTopic(label, Map.of());
    }

    static String newTopic(String label, Map<String,String> overrides) throws Exception {
        String name = "sentinel.snt02." + label + "." + UUID.randomUUID().toString().replace("-","");
        try (var admin = Admin.create(Map.of("bootstrap.servers",bootstrap(),"request.timeout.ms","5000",
                "default.api.timeout.ms","12000"))) {
            var policy = new HashMap<>(Map.of("cleanup.policy","delete","retention.ms","3600000"));
            policy.putAll(overrides);
            var topic = new NewTopic(name,3,(short)1).configs(policy);
            admin.createTopics(List.of(topic)).all().get(14,TimeUnit.SECONDS);
        }
        return name;
    }

    static KafkaMarketSink sink(String topic, String producer) {
        return sinkTo(topic,producer,bootstrap(),Duration.ofSeconds(8));
    }

    static KafkaMarketSink sinkTo(String topic,String producer,String broker,Duration delivery) {
        return new KafkaMarketSink(topic,producer,broker,new Properties(),Duration.ofMillis(1000),delivery);
    }

    static KafkaConsumer<String,byte[]> reader(String topic) {
        var props = new Properties();
        props.put("bootstrap.servers",bootstrap());
        props.put("group.id","sentinel-snt02-observer-" + UUID.randomUUID());
        props.put("isolation.level","read_committed");
        props.put("enable.auto.commit","false");
        var client = new KafkaConsumer<>(props,new StringDeserializer(),new ByteArrayDeserializer());
        List<TopicPartition> partitions = new ArrayList<>();
        for(int i=0;i<3;i++) partitions.add(new TopicPartition(topic,i));
        client.assign(partitions);
        client.seekToBeginning(partitions);
        return client;
    }

    static List<UUID> observed(String topic,int count) {
        var ids = new ArrayList<UUID>();
        try (var consumer = reader(topic)) {
            long until = System.nanoTime()+Duration.ofSeconds(12).toNanos();
            while (ids.size()<count && System.nanoTime()<until) {
                for (var record : consumer.poll(Duration.ofMillis(50))) {
                    var event = ReferenceFormat.mapper().readTree(record.value());
                    assertThat(event.path("schemaVersion").asInt()).isOne();
                    assertThat(event.path("observation").path("scope").asString()).isEqualTo("SYNTHETIC");
                    assertThat(event.path("sqlDurabilityObservedAt").isString()).isTrue();
                    assertThat(record.key()).isEqualTo(event.path("observation").path("instrument").path("securityId").asString());
                    ids.add(UUID.fromString(event.path("observation").path("id").asString()));
                }
            }
        }
        return List.copyOf(ids);
    }

    @Override public void close() { context.close(); }
}
