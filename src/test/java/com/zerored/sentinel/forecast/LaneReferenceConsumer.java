package com.zerored.sentinel.forecast;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import tools.jackson.databind.json.JsonMapper;

/** Read-committed broker qualification from a separate JVM and relational store. */
public final class LaneReferenceConsumer {
    private LaneReferenceConsumer() {}

    public static void main(String[] args) throws Exception {
        var json=new JsonMapper();
        String topic=env("TOPIC");
        String recipient=env("RECIPIENT");
        var props=new Properties();
        props.setProperty("bootstrap.servers",env("BOOTSTRAP"));
        props.setProperty("enable.auto.commit","false");
        props.setProperty("auto.offset.reset","earliest");
        props.setProperty("isolation.level","read_committed");
        props.setProperty("group.id",env("GROUP"));
        props.setProperty("max.poll.records","16");
        props.setProperty("session.timeout.ms","6500");
        props.setProperty("heartbeat.interval.ms","1000");
        var cipher=new LaneCipher(json,topic,recipient,Path.of(env("KEY_FILE")));
        try (var database=DriverManager.getConnection(env("DB"),"postgres",env("DB_PASSWORD"));
             var kafka=new KafkaConsumer<>(props,new StringDeserializer(),new ByteArrayDeserializer())) {
            var journal=new LaneReferenceJournal(database,json,env("DATABASE_SCHEMA"),recipient);
            kafka.subscribe(List.of(topic));
            while (!Thread.currentThread().isInterrupted()) {
                for (var record:kafka.poll(Duration.ofMillis(200))) {
                    try {
                        var event=cipher.open(record.value());
                        ForecastCatalog.require(event.path("forecastId").asString().equals(record.key()));
                        journal.receive(event);
                        if ("crash".equals(args[0]) && env("CRASH_CUT").equals(event.path("cut").asString())) {
                            Runtime.getRuntime().halt(42);
                        }
                    } catch (IllegalArgumentException refused) {
                        journal.rejected(record.topic(),record.partition(),record.offset());
                    }
                    kafka.commitSync(Map.of(new TopicPartition(record.topic(),record.partition()),new OffsetAndMetadata(record.offset()+1)),
                            Duration.ofSeconds(10));
                }
            }
        }
    }

    static String env(String setting) {
        return java.util.Objects.requireNonNull(System.getenv("SNT10B_REF_"+setting),setting);
    }
}
