package com.zerored.sentinel.market.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import com.zerored.sentinel.market.FixtureBroker;
import com.zerored.sentinel.market.MarketGateway;
import com.zerored.sentinel.market.MarketMeters;
import com.zerored.sentinel.market.MarketRuntime;
import com.zerored.sentinel.market.MarketSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.context.support.GenericApplicationContext;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.MarketNormalizer.Admission;
import static com.zerored.sentinel.market.WireFixture.*;
import static com.zerored.sentinel.market.store.MarketQaSupport.*;
import static org.assertj.core.api.Assertions.*;

/** QA main loaded from test classes next to the sealed Boot JAR. No vendor network endpoint is available here. */
public final class PackagedAcquisitionFixture {
    private PackagedAcquisitionFixture() {}

    public static void main(String[] args) throws Exception {
        assertThat(MarketRuntime.class.getResource("MarketRuntime.class").toString()).contains("BOOT-INF/classes");
        run(Path.of(args[0]));
    }

    static void run(Path files) throws Exception {
        try (var seed = new MarketQaSupport(files)) {
            seed.journal.disarm(seed.stream);
            assertThat(seed.journal.release(seed.lease)).isTrue();

            var bss = new FixtureBroker.Bss(CLOCK, "sentinel", 1, new FixtureBroker.AllocationGroup(1));
            bss.useSession(seed.stream.sessionId());
            var socket = new FixtureBroker.Socket();
            String topic = newTopic("packaged");
            String unavailableTopic = newTopic("insufficient-isr", Map.of("min.insync.replicas", "2"));
            try (var check = sink(unavailableTopic, unavailableTopic)) {
                assertThatThrownBy(() -> check.verifyTopic(1, 1, Duration.ofHours(1)))
                        .hasMessageContaining("replication readiness failed");
            }
            var registry = new SimpleMeterRegistry();
            var pendingBudget = new AtomicInteger(200);
            try {
                var gate = (org.springframework.context.ApplicationContextInitializer<GenericApplicationContext>) context ->
                        context.registerBean("packagedFixtureRuntime", MarketRuntime.class, () -> new MarketRuntime(
                                context.getBean(MarketSettings.class),
                                new MarketRuntime.Plan(Scope.SYNTHETIC, new MarketGateway.Grant("fixture-package",
                                        "demo-fixture", now().plusSeconds(3600), Duration.ofHours(1), false), pendingBudget.get()),
                                context.getBean(MarketJournal.class),
                                bss, FixtureBroker.authority("sentinel", 1), socket, () -> seed.roster,
                                calendar(seed.roster, now()), sink(topic, topic), new MarketMeters(registry), () -> {
                                    context.getBean(MarketJournal.class).verifyDeploymentDatabase(System.getenv("SENTINEL_IT_DB_USER"));
                                    try (var check = sink(topic, topic)) {
                                        check.verifyTopic(1, 1, Duration.ofHours(1));
                                    }
                                }, CLOCK));
                MarketRuntime runtime;
                try (var active = start(seed.schema, files, Map.of(), gate)) {
                    runtime = active.getBean(MarketRuntime.class);
                    assertThat(runtime.isRunning()).isTrue();
                    assertThat(runtime.status().gateway().dispatched()).isEqualTo(50);
                    assertThat(runtime.status().gateway().firstObserved()).isZero();
                    var health = active.getBean("marketAcquisition", HealthIndicator.class);
                    assertThat(health.health().getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
                    assertThat(bss.hasClaim()).isTrue();
                    var first = socket.latest();
                    emitCohort(first, 12500);
                    await(() -> runtime.status().serving(), "50 current deliveries");
                    assertThat(health.health().getStatus()).isEqualTo(Status.UP);
                    await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged() == 50, "first publication");
                    bss.nextGeneration();
                    await(() -> {
                        var current = runtime.status().gateway();
                        return current != null && current.generation() == 2 && current.dispatched() == 50
                                && current.firstObserved() == 0;
                    }, "second-generation dispatch");
                    long second = now().getEpochSecond();
                    first.emit(frame(packet(token(0), second, second, 12345, 9, 99, 15, 25, 0)));
                    emitCohort(socket.latest(), 13000);
                    await(() -> runtime.status().serving(), "50 current deliveries after rotation");
                    await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged() == 100, "second publication");
                    assertThat(runtime.status().gateway().withheldFrames()).isPositive();
                    verifyCrossSystem(seed, topic, 100);
                }
                assertThat(runtime.status().acquisition()).isEqualTo("STOPPED");
                assertThat(runtime.status().pending()).isZero();
                assertThat(bss.hasClaim()).isFalse();
                assertThat(ownerRows(seed)).isZero();

                seed.lease = seed.journal.claim(Scope.SYNTHETIC, UUID.randomUUID());
                var metadata = bss.status().session();
                seed.stream = seed.journal.open(seed.lease, metadata.generation(), metadata.revision(),
                        metadata.sessionId(), now().plusSeconds(90));
                assertThat(seed.stream).isNotNull();
                seed.admission = new Admission(seed.stream, seed.roster, seed.roster.authorized().keySet(),
                        now().plusSeconds(60), "fixture-package", now().plusSeconds(3600), Duration.ofHours(1), false);
                long second = now().getEpochSecond();
                var waiting = seed.input(seed.normalizer(), packet(token(0), second, second, 17000, 8, 155, 9, 12, 0));
                assertThat(seed.admit(waiting).getFirst().disposition()).isEqualTo(Disposition.ACCEPTED);
                assertThat(seed.journal.backlog(Scope.SYNTHETIC).waiting()).isOne();
                seed.journal.disarm(seed.stream);
                assertThat(seed.journal.release(seed.lease)).isTrue();

                pendingBudget.set(1);
                try (var recovering = start(seed.schema, files, Map.of(), gate)) {
                    assertThat(recovering.getBean(MarketRuntime.class).status().gateway().firstObserved()).isZero();
                    assertThat(seed.journal.backlog(Scope.SYNTHETIC).waiting()).isZero();
                    assertThat(observed(topic, 101)).contains(waiting.id());
                }
                assertThat(bss.hasClaim()).isFalse();
                assertThat(ownerRows(seed)).isZero();
                pendingBudget.set(200);
                socket.refuseFutureUpgrades();
                assertThatThrownBy(() -> start(seed.schema, files,
                        Map.of("sentinel.acquisition.startup-timeout","1200ms"), gate))
                        .hasStackTraceContaining("SUBSCRIPTION_STARTUP_TIMEOUT");
                assertThat(bss.hasClaim()).isFalse();
                assertThat(ownerRows(seed)).isZero();
                verifyCrossSystem(seed, topic, 101);

                assertThatThrownBy(() -> start(seed.schema, files, Map.of("sentinel.acquisition.enabled",true,
                        "sentinel.provider.live-enabled",true,"sentinel.messaging.enabled",true,"sentinel.bss.enabled",true),
                        context -> {})).hasStackTraceContaining("requires a pinned owner approval key");
                assertThat(ownerRows(seed)).isZero();
                System.out.println("SNT02R PACKAGED 50+50 committed, two generations, exact SQL/Kafka IDs=101 including pre-start backlog replay, clean release, refused activation clean");
            } finally {
                registry.close();
            }
        }
    }

    private static void emitCohort(FixtureBroker.Socket.Link attempt, int price) {
        long second = now().getEpochSecond();
        for (int i = 0; i < 50; i++) {
            attempt.emit(frame(packet(token(i), second, second, price + i, 3, 150, 9, 12, 0)));
        }
    }

    private static int ownerRows(MarketQaSupport seed) {
        return seed.jdbc.queryForObject("SELECT count(*) FROM " + seed.table("market_owner")
                + " WHERE scope='SYNTHETIC' AND owner_id IS NOT NULL", Integer.class);
    }

    private static void verifyCrossSystem(MarketQaSupport seed, String topic, int expected) {
        List<UUID> sql = seed.jdbc.query("SELECT id FROM " + seed.table("market_observation"),
                (rs, i) -> rs.getObject(1, UUID.class));
        assertThat(sql).hasSize(expected).doesNotHaveDuplicates();
        assertThat(observed(topic, expected)).containsExactlyInAnyOrderElementsOf(sql);
        assertThat(seed.journal.backlog(Scope.SYNTHETIC)).isEqualTo(new MarketJournal.Backlog(0, expected, 0));
    }

    private static void await(BooleanSupplier condition, String reason) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(25);
        assertThat(condition.getAsBoolean()).describedAs(reason).isTrue();
    }
}
