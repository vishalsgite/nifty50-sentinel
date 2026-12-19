package com.zerored.sentinel.market.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.zerored.sentinel.market.MarketIntake;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.market.MarketSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static com.zerored.sentinel.market.store.MarketQaSupport.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfSystemProperty(named="sentinel.fixture.dependency-pause",matches="true")
class MarketDependencyIT {
    @TempDir Path files;

    @Test
    void compoundPauseResumesWithExactAcceptedIds() throws Exception {
        String run = System.getenv("SENTINEL_SNT02_DOCKER_RUN");
        assertThat(run).matches("[a-f0-9]{12}");
        boolean calculations=Boolean.getBoolean("sentinel.fixture.calculation-outage");
        boolean closure=Boolean.getBoolean("sentinel.fixture.closure-calculation-outage");
        if(closure) assertThat(calculations).isTrue();
        String database = ownedResource(run,System.getenv("SENTINEL_SNT02_DB_CONTAINER"),
                closure?"/sentinel-closure-"+run+"-pg":calculations?"/sentinel-r-"+run+"-pg":"/sentinel_it_"+run,calculations,closure);
        String kafka = ownedResource(run,System.getenv("SENTINEL_SNT02_KAFKA_CONTAINER"),
                closure?"/sentinel-closure-"+run+"-kafka":calculations?"/sentinel-r-"+run+"-broker":"/sentinel_kafka_"+run,calculations,closure);

        try (var rig = new MarketQaSupport(files);
             var analytics=CapacityAnalytics.open(rig,files,calculations?"technical":"acquisition")) {
            String topic = newTopic("compound");
            var retryCount = new java.util.concurrent.atomic.AtomicInteger();
            var events = new java.util.concurrent.CopyOnWriteArrayList<Result>();
            var problems = new java.util.concurrent.CopyOnWriteArrayList<Receipt>();
            var settings = new MarketSettings.Buffers(65536,250,64,128,Duration.ofMillis(12),Duration.ofSeconds(3),
                    Duration.ofSeconds(2),Duration.ofSeconds(20));
            boolean pgPaused = false, kafkaPaused = false;
            try (var sink = sinkTo(topic,topic,bootstrap(),Duration.ofMillis(2000));
                 var intake = new MarketIntake(rig.journal,rig.lease,rig.normalizer(),settings,new MarketIntake.Witness() {
                     @Override public void committed(Result result,long at) { events.add(result); }
                     @Override public void retry() { retryCount.incrementAndGet(); }
                     @Override public void unreconciled(List<Receipt> receipts) { problems.addAll(receipts); }
                 })) {
                var publisher = new MarketOutbox(rig.journal,rig.lease,sink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                try {
                    docker("pause",kafka);
                    kafkaPaused=true;
                    docker("pause",database);
                    pgPaused=true;
                    for (int i=0;i<10;i++) {
                        var n = now();
                        long source=n.getEpochSecond()-(calculations?920:0);
                        var snapshot = packet(token(i),source,source,12500+i,1,100+i,5,6,0);
                        assertThat(intake.offer(new MarketNormalizer.Frame(rig.admission,i+1,n,System.nanoTime(),frame(snapshot)))).isTrue();
                    }
                    await(() -> retryCount.get()>0,Duration.ofSeconds(12),"PostgreSQL retry");
                    assertThat(events).isEmpty();
                    assertThat(publisher.publishOnce().status()).isEqualTo(MarketOutbox.Status.RETRY);
                    docker("unpause",database);
                    pgPaused=false;
                    await(() -> events.size()==10,Duration.ofSeconds(12),"SQL drain");
                    assertThat(events).extracting(Result::disposition).containsOnly(Disposition.ACCEPTED);
                    assertThat(publisher.publishOnce().status()).isEqualTo(MarketOutbox.Status.RETRY);
                    assertThat(rig.journal.backlog(Scope.SYNTHETIC)).isEqualTo(new MarketJournal.Backlog(10,0,0));
                    docker("unpause",kafka);
                    kafkaPaused=false;
                    try (var healthySink = sink(topic,topic)) {
                        var restored = new MarketOutbox(rig.journal,rig.lease,healthySink,16,CLOCK,() -> true,new MarketOutbox.Witness(){});
                        assertThat(restored.publishOnce().acknowledged()).isEqualTo(10);
                    }
                    List<UUID> exact = events.stream().map(Result::observationId).toList();
                    assertThat(observed(topic,10)).containsExactlyInAnyOrderElementsOf(exact);
                    assertThat(rig.jdbc.query("SELECT id FROM " + rig.table("market_observation"),
                            (rs,i)->rs.getObject(1,UUID.class))).containsExactlyInAnyOrderElementsOf(exact);
                    assertThat(problems).isEmpty();
                    assertThat(rig.journal.backlog(Scope.SYNTHETIC)).isEqualTo(new MarketJournal.Backlog(0,10,0));
                    if (calculations) {
                        await(() -> rig.jdbc.queryForObject("SELECT count(*) FROM "+rig.table("calculation_revision")
                                +" WHERE family='technical' AND known_at IS NOT NULL",Integer.class)==30,
                                Duration.ofSeconds(45),"30 automatically recovered calculation cuts");
                        assertThat(rig.jdbc.queryForObject("SELECT count(*) FROM "+rig.table("calculation_work"),
                                Integer.class)).isZero();
                        System.out.println("SNT04R RECOVERY compound pause, 10 matched observations, 30 technical results, work drained");
                    } else {
                        System.out.println("SNT02 RECOVERY paused PostgreSQL and Kafka, exact IDs=10, intake retry batches="+retryCount.get());
                    }
                } finally {
                    if (pgPaused) docker("unpause",database);
                    if (kafkaPaused) docker("unpause",kafka);
                }
            }
        }
    }

    private static String ownedResource(String run,String id,String name,boolean calculations,boolean closure) throws Exception {
        assertThat(id).matches("[a-f0-9]{64}");
        assertThat(docker("inspect","--format","{{.Name}}",id)).isEqualTo(name);
        var labels = ReferenceFormat.mapper().readTree(docker("inspect","--format","{{json .Config.Labels}}",id));
        if (closure) assertThat(labels.path("sentinel.phase").asString()).isEqualTo("snt0405rc-"+run);
        else if (calculations) assertThat(labels.path("sentinel.phase").asString()).isEqualTo("snt0405r");
        else assertThat(labels.path("com.zerored.sentinel.snt02").asString()).isEqualTo(run);
        return id;
    }

    private static String docker(String... command) throws Exception {
        var args = new ArrayList<String>();
        args.add("docker");
        args.addAll(List.of(command));
        var process = new ProcessBuilder(args).redirectErrorStream(true).start();
        try {
            assertThat(process.waitFor(12,TimeUnit.SECONDS)).isTrue();
            String result = new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).trim();
            assertThat(process.exitValue()).describedAs("%s",result).isZero();
            return result;
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }

    private static void await(BooleanSupplier condition,Duration timeout,String label) throws Exception {
        long end = System.nanoTime()+timeout.toNanos();
        while (!condition.getAsBoolean() && System.nanoTime()<end) Thread.sleep(25);
        assertThat(condition.getAsBoolean()).describedAs(label).isTrue();
    }
}
