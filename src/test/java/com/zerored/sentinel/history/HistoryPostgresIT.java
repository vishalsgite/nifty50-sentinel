package com.zerored.sentinel.history;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ImportOutcome;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.importing.LocalReferenceImport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.history.History.*;
import static com.zerored.sentinel.history.HistoryContractTest.send;
import static org.assertj.core.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HistoryPostgresIT {
    private static final LocalDate FIRST = LocalDate.of(2026,12,14);
    private static final int BENCH_DAYS = Integer.getInteger("sentinel.history.dailyRangeDays",32);
    private static final LocalDate BENCH_START = FIRST.minusDays(BENCH_DAYS);
    private static final Instant FIRST_OPEN = FIRST.atTime(9,15).atZone(EXCHANGE_ZONE).toInstant();
    private static final Instant SECOND_OPEN = FIRST_OPEN.plus(1,ChronoUnit.DAYS);
    private static final String READER = "history-fixture-reader-000000000001";
    private static final String OPERATOR = "history-fixture-operator-0000000001";
    private static final String SCHEMA = "sentinel_h_" + UUID.randomUUID().toString().replace("-","");
    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicInteger requests = new AtomicInteger();
    private final java.util.concurrent.atomic.AtomicReference<String> body = new java.util.concurrent.atomic.AtomicReference<>();
    private Path temp;
    private ConfigurableApplicationContext application;
    private HistoryContractTest.Loopback fixture;
    private Map<String,Object> props;
    private HistoryStore store;
    private HistoricalPlanner planner;
    private JdbcTemplate jdbc;
    private UUID former;
    private UUID retained;
    private UUID successor;
    private Instant knowledge;

    @BeforeAll
    void boot(@TempDir Path directory) throws Exception {
        temp = directory;
        String url = System.getenv("SENTINEL_HISTORY_IT_DB_URL");
        if (!ReferenceFormat.matches(url,"jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{2,5}/sentinel_snt03")) {
            throw new IllegalStateException("Dedicated loopback SNT-03 PostgreSQL fixture required");
        }
        fixture = new HistoryContractTest.Loopback();
        body.set("{\"status\":\"success\",\"data\":{\"candles\":[]}}");
        fixture.operation.set(exchange -> {
            requests.incrementAndGet();
            send(exchange,200,body.get());
        });
        // A regular day, a split special session, and an explicit whole local day closure.
        var from = BENCH_START.atStartOfDay(EXCHANGE_ZONE).toInstant();
        var ended = FIRST.plusDays(3).atStartOfDay(EXCHANGE_ZONE).toInstant();
        var periods = new ArrayList<MarketCalendar.Window>();
        for (LocalDate date = BENCH_START; date.isBefore(FIRST); date = date.plusDays(1)) {
            var day = date.atStartOfDay(EXCHANGE_ZONE).toInstant();
            var open = date.atTime(9,15).atZone(EXCHANGE_ZONE).toInstant();
            var weekday = date.getDayOfWeek().getValue() <= 5;
            periods.add(new MarketCalendar.Window(weekday ? Phase.CONTINUOUS : Phase.HOLIDAY,
                    weekday ? open : day,weekday ? open.plusSeconds(22_500) : day.plusSeconds(86_400)));
        }
        periods.addAll(List.of(new MarketCalendar.Window(Phase.CONTINUOUS,FIRST_OPEN,FIRST_OPEN.plusSeconds(600)),
                new MarketCalendar.Window(Phase.SPECIAL_CONTINUOUS,SECOND_OPEN,SECOND_OPEN.plusSeconds(300)),
                new MarketCalendar.Window(Phase.SPECIAL_CONTINUOUS,SECOND_OPEN.plusSeconds(600),SECOND_OPEN.plusSeconds(900)),
                new MarketCalendar.Window(Phase.HOLIDAY,FIRST.plusDays(2).atStartOfDay(EXCHANGE_ZONE).toInstant(),ended)));
        var edition = new MarketCalendar.Edition(1,Scope.SYNTHETIC,"fixture-nse-cash","v1","Asia/Kolkata",
                "fixture-calendar-v1",from,ended,from.minusSeconds(30),Instant.now().plusSeconds(7200).truncatedTo(ChronoUnit.MICROS),
                periods);
        byte[] calendar = ReferenceFormat.mapper().writeValueAsBytes(edition);
        var calendarFile = Files.write(temp.resolve("calendar.json"),calendar);

        props = new HashMap<>(Map.ofEntries(Map.entry("spring.datasource.url",url),
                Map.entry("spring.datasource.username",System.getenv("SENTINEL_HISTORY_IT_DB_USER")),
                Map.entry("spring.datasource.password",System.getenv("SENTINEL_HISTORY_IT_DB_PASSWORD")),
                Map.entry("sentinel.storage.database","sentinel_snt03"),Map.entry("sentinel.storage.schema",SCHEMA),
                Map.entry("spring.flyway.create-schemas","true"),Map.entry("sentinel.installation-id","history-fixture"),
                Map.entry("sentinel.imports.root",temp.toString()),Map.entry("sentinel.history.enabled","true"),
                Map.entry("sentinel.history.fixture-endpoint",fixture.uri().toString()),
                Map.entry("sentinel.history.fixture-basis","UNADJUSTED"),
                Map.entry("sentinel.history.calendar-file",calendarFile.toString()),
                Map.entry("sentinel.history.calendar-sha256",MarketNormalizer.digest(calendar)),
                Map.entry("sentinel.history.fixture-expires-at",Instant.now().plusSeconds(1800).truncatedTo(ChronoUnit.MICROS).toString()),
                Map.entry("sentinel.history.read-bearer",READER),Map.entry("sentinel.history.operator-bearer",OPERATOR),
                Map.entry("sentinel.history.workers","1"),Map.entry("sentinel.history.poll-delay","5m"),
                Map.entry("sentinel.history.candles-per-request","5"),Map.entry("server.address","127.0.0.1"),
                Map.entry("server.port","0"),Map.entry("logging.level.root","WARN")));
        if (Boolean.getBoolean("sentinel.fixture.verify-history-calculations")) {
            props.putAll(Map.of("sentinel.technical.enabled",true,"sentinel.calculations.technical",true,
                    "sentinel.technical.read-bearer",READER,"sentinel.technical.operator-bearer",OPERATOR,
                    "sentinel.technical.calendar-file",calendarFile.toString(),
                    "sentinel.technical.calendar-sha256",MarketNormalizer.digest(calendar),
                    "sentinel.technical.fixture-expires-at",props.get("sentinel.history.fixture-expires-at")));
        }
        start();
        seedReference();
    }

    private void start() {
        var boot = new SpringApplication(SentinelApplication.class);
        boot.setAdditionalProfiles("integration");
        boot.addInitializers(ctx -> ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("snt03",props)));
        application = boot.run();
        store = application.getBean(HistoryStore.class);
        planner = application.getBean(HistoricalPlanner.class);
        jdbc = application.getBean(JdbcTemplate.class);
    }

    private void seedReference() throws Exception {
        var json = ReferenceFormat.mapper();
        var root = (ObjectNode) json.readTree(Files.readAllBytes(Path.of("fixtures/reference/synthetic-50-v1.json")));
        ((ObjectNode)root.path("manifest")).put("sourceVersion","snt03-cash-fixture");
        var slices = root.withArray("slices");
        var first = (ObjectNode)slices.get(0);
        first.put("effectiveTo",SECOND_OPEN.toString());
        first.put("effectiveFrom",BENCH_START.atStartOfDay(EXCHANGE_ZONE).toInstant().toString());
        String weightCut=BENCH_START.minusDays(2).atStartOfDay(EXCHANGE_ZONE).toInstant().toString();
        first.withObject("weights").put("observedThrough",weightCut).put("publishedThrough",weightCut);
        var members = first.withArray("members");
        for (int i = 0; i < members.size(); i++) {
            var mapping = (ObjectNode) members.get(i).path("primaryListing").path("mappings").get(0);
            mapping.put("token",Long.toString(0x80000001L + 256L*i));
        }
        former = UUID.fromString(members.get(0).path("primaryListing").path("id").asString());
        retained = UUID.fromString(members.get(1).path("primaryListing").path("id").asString());
        var second = first.deepCopy();
        second.put("effectiveFrom",SECOND_OPEN.toString());
        second.remove("effectiveTo");
        var next = (ObjectNode) second.withArray("members").get(0);
        for (String id : List.of("companyId","issuerId","securityId")) next.put(id,UUID.randomUUID().toString());
        next.put("companyName","SNT03 Successor Fixture");
        next.put("issuerName","SNT03 Successor Fixture");
        next.put("isin",syntheticIsin());
        next.withArray("alternateListings").removeAll();
        var listing = next.withObject("primaryListing");
        successor = UUID.randomUUID();
        listing.put("symbol","SNTTHREE").put("id",successor.toString());
        listing.withArray("aliases").removeAll();
        var same = (ObjectNode) second.withArray("members").get(1).path("primaryListing");
        String previous = same.path("symbol").asString();
        same.put("symbol","SNTRENAMED");
        same.withArray("aliases").add(previous);
        ((ObjectNode)same.withArray("mappings").get(0)).put("token","2147510017");
        ((ObjectNode) second.withArray("members").get(2).path("primaryListing")).put("status","SUSPENDED");
        slices.add(second);
        byte[] bytes = json.writeValueAsBytes(root);
        Files.write(temp.resolve("references.json"),bytes);
        var admitted = application.getBean(LocalReferenceImport.class).run("references.json",MarketNormalizer.digest(bytes));
        assertThat(admitted.disposition()).describedAs("reference issues: %s",admitted.issues())
                .isEqualTo(ImportOutcome.Disposition.ACCEPTED);
        awaitCut(admitted.knownAt());
        knowledge = ReferenceFormat.now(java.time.Clock.systemUTC());
    }

    @AfterAll
    void close() {
        if (application != null) application.close();
        if (fixture != null) fixture.close();
    }

    @Test
    void referenceCalendarAndWindowSplittingUseTheRequestedDateAndKnownEdition() {
        var results = planner.plan(plan(Mode.FULL,Set.of(former,retained,successor),Set.of(Interval.MINUTE),3,5));
        var first = results.stream().filter(row -> row.date().equals(FIRST) && row.listing().equals(former)).toList();
        assertThat(first).hasSize(2);
        assertThat(first.getFirst().requestTo()).isEqualTo(first.getLast().requestFrom());
        assertThat(first.getFirst().slots()).hasSize(5);
        assertThat(first.getLast().slots()).hasSize(5);
        var historic = first.getFirst().instrument();
        var switched = results.stream().filter(row -> row.date().equals(FIRST.plusDays(1)) && row.listing().equals(successor))
                .filter(row -> row.excluded() == null).findFirst().orElseThrow();
        assertThat(switched.instrument().token()).isEqualTo(historic.token());
        assertThat(switched.instrument().security()).isNotEqualTo(historic.security());
        assertThat(results).anyMatch(row -> row.listing().equals(former) && row.date().equals(FIRST.plusDays(1))
                && row.excluded() == Disposition.NOT_MEMBER);
        assertThat(results).anyMatch(row -> row.listing().equals(retained) && row.date().equals(FIRST.plusDays(1))
                && row.instrument().symbol().equals("SNTRENAMED") && !row.instrument().token().equals("2147483905"));
        assertThat(results).anyMatch(row -> row.listing().equals(successor) && row.excluded() == Disposition.HOLIDAY);
        var universe = planner.plan(plan(Mode.FULL,Set.of(),Set.of(Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES),2,5));
        assertThat(universe).anyMatch(row -> row.excluded() == Disposition.SUSPENDED);
        assertThat(universe).anyMatch(row -> row.excluded() == Disposition.PARTIAL
                && "NO_COMPLETE_INTERVAL".equals(row.reason()));
        assertThat(universe.stream().filter(row -> row.date().equals(FIRST)).map(Window::listing).distinct()).hasSize(50);
    }

    @Test
    void versionedHttpWorkerFencesClaimsAndReadsCorrectionsAtStrictCut() throws Exception {
        var automatic=Boolean.getBoolean("sentinel.fixture.verify-history-calculations");
        if (automatic) {
            assertThat(jdbc.update("DELETE FROM "+SCHEMA+".calculation_dispatch_grant WHERE kind='HISTORY'")).isOne();
        }
        var plan = plan(Mode.FULL,Set.of(retained),Set.of(Interval.FIVE_MINUTES),1,30);
        var raw = ReferenceFormat.mapper().writeValueAsString(plan);
        assertThat(request("/jobs","POST",READER,raw).statusCode()).isEqualTo(401);
        assertThat(request("/jobs","POST",OPERATOR,raw).statusCode()).isEqualTo(202);
        var secondary = plan(Mode.INCREMENTAL,Set.of(retained),Set.of(Interval.FIVE_MINUTES),1,30);
        store.submit(secondary,planner.plan(secondary),20_000,store.databaseNow().plusSeconds(600));
        var pool = Executors.newFixedThreadPool(2);
        try {
            var calls = pool.<HistoryStore.Claim>invokeAll(List.of(() -> store.claim(Duration.ofSeconds(10)),() -> store.claim(Duration.ofSeconds(10))));
            assertThat(calls.stream().filter(f -> {
                try { return f.get() != null; } catch (Exception failure) { throw new AssertionError(failure); }
            })).hasSize(1);
            var lease = calls.stream().map(f -> {
                try { return f.get(); } catch (Exception failure) { throw new AssertionError(failure); }
            }).filter(java.util.Objects::nonNull).findFirst().orElseThrow();
            var late = new HistoryStore.Claim(lease.id(),UUID.randomUUID(),lease.window(),lease.attempt());
            var batch = HistoryContractTest.decode(candles("100","101"));
            var assessed = HistoryAssessment.assess(lease.window(),batch,store.databaseNow());
            assertThat(store.finish(late,batch,assessed,store.databaseNow(),store.databaseNow().plusSeconds(60),null)).isFalse();
            // Release the claim as if a worker checkpointed an interruption before HTTP.
            jdbc.update("UPDATE " + SCHEMA + ".history_window SET lease_until=clock_timestamp() WHERE id=?",lease.id());
        } finally {
            pool.shutdownNow();
        }
        int before = requests.get();
        body.set(body(candles("100","101")));
        assertThat(application.getBean(HistoryWorker.class).runOnce()).isTrue();
        assertThat(requests.get() - before).isOne();
        assertThat(store.status(plan.id()).done()).isOne();
        assertThat(store.status(secondary.id()).done()).isOne();
        assertThat(store.coverage(secondary.id(),store.databaseNow(),null,10).getFirst().disposition()).isEqualTo(Disposition.COMPLETE);
        var original = visible(retained,store.databaseNow());
        assertThat(original).hasSize(2);
        assertThat(original.getFirst().instrument().listing()).isEqualTo(retained);
        assertThat(visible(retained,original.getFirst().knownAt())).isEmpty();
        var equal = request("/candles?listing=" + retained + "&basis=UNADJUSTED&interval=FIVE_MINUTES&from="
                + FIRST + "&toExclusive=" + FIRST.plusDays(1) + "&knownBefore=" + store.databaseNow(),
                "GET",READER,null);
        assertThat(equal.statusCode()).isEqualTo(200);
        assertThat(ReferenceFormat.mapper().readTree(equal.body()).path("data")).hasSize(2);

        if (automatic) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+SCHEMA+".calculation_work WHERE kind='HISTORY'",
                    Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+SCHEMA+".history_result WHERE witnessed_at IS NOT NULL"
                    +" AND calculation_enqueued_at IS NULL",Integer.class)).isOne();
            jdbc.update("INSERT INTO "+SCHEMA+".calculation_dispatch_grant (kind,until_at,cadence_seconds) VALUES ('HISTORY',?,1)",
                    store.databaseNow().plusSeconds(600).atOffset(java.time.ZoneOffset.UTC));
            awaitTechnicalReturn("0.01",false);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+SCHEMA+".history_result WHERE calculation_enqueued_at IS NOT NULL",
                    Integer.class)).isOne();
            System.out.println("CLOSURE historical startup reconciliation recovered one exact witnessed result");
        }
        var repair = plan(Mode.REPAIR,Set.of(retained),Set.of(Interval.FIVE_MINUTES),1,30);
        store.submit(repair,planner.plan(repair),20_000,store.databaseNow().plusSeconds(600));
        assertThat(store.status(repair.id()).done()).isOne();

        var refresh = plan(Mode.RECONCILE,Set.of(retained),Set.of(Interval.FIVE_MINUTES),1,30);
        store.submit(refresh,planner.plan(refresh),20_000,store.databaseNow().plusSeconds(600));
        body.set(body(candles("102","101")));
        awaitBudget();
        assertThat(application.getBean(HistoryWorker.class).runOnce()).isTrue();
        var corrected = visible(retained,store.databaseNow());
        assertThat(corrected).hasSize(2);
        assertThat(corrected.getFirst().candle().values().close()).isEqualByComparingTo("102");
        assertThat(corrected.getFirst().predecessor()).isEqualTo(original.getFirst().id());
        assertThat(corrected.getLast().id()).isEqualTo(original.getLast().id());
        assertThat(visible(retained,corrected.getFirst().knownAt())).extracting(Revision::id)
                .containsExactlyElementsOf(original.stream().map(Revision::id).toList());

        if (automatic) {
            awaitTechnicalReturn("-0.00980392156862745",true);
            System.out.println("SNT04R HISTORY witnessed import and linked automatic correction through causal cut");
        }
        application.close();
        start();
        assertThat(visible(retained,store.databaseNow())).extracting(Revision::id)
                .containsExactlyElementsOf(corrected.stream().map(Revision::id).toList());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + SCHEMA
                + ".flyway_schema_history WHERE version IN ('1','2','3','4','5') AND success",Integer.class)).isEqualTo(5);
    }

    @Test
    void cancellationAndDependencyFailureCannotAdvanceAnObsoleteCheckpoint() throws Exception {
        var cancelled = plan(Mode.RECONCILE,Set.of(former),Set.of(Interval.DAILY),1,10);
        store.submit(cancelled,planner.plan(cancelled),20_000,store.databaseNow().plusSeconds(600));
        var lease = store.claim(Duration.ofSeconds(30));
        assertThat(lease).isNotNull();
        assertThat(request("/jobs/" + cancelled.id(),"DELETE",OPERATOR,null).statusCode()).isEqualTo(204);
        var batch = HistoryContractTest.decode("");
        assertThat(store.finish(lease,batch,HistoryAssessment.assess(lease.window(),batch,store.databaseNow()),
                store.databaseNow(),store.databaseNow().plusSeconds(60),null)).isFalse();
        assertThat(store.status(cancelled.id()).cancelled()).isTrue();
        assertThat(store.status(cancelled.id()).done()).isZero();
        assertThat(store.claim(Duration.ofSeconds(30))).isNull();

        var next = plan(Mode.RECONCILE,Set.of(former),Set.of(Interval.DAILY),1,11);
        store.submit(next,planner.plan(next),20_000,store.databaseNow().plusSeconds(600));
        var current = store.claim(Duration.ofSeconds(30));
        assertThat(current).isNotNull();
        // PostgreSQL timeout/transaction rollback: the result cannot advance on a failed insert.
        var invalid = new Batch(List.of(),0,store.databaseNow().plusSeconds(1),1L,null,null);
        Instant now = store.databaseNow();
        assertThatThrownBy(() -> store.finish(current,invalid,HistoryAssessment.assess(current.window(),invalid,now),
                now,now.plusSeconds(60),null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.status(next.id()).done()).isZero();
        assertThat(store.coverage(next.id(),store.databaseNow(),null,10)).isEmpty();
        store.retry(current,"DEPENDENCY_RETRY",Duration.ZERO,false);
        var resumed = store.claim(Duration.ofSeconds(30));
        assertThat(resumed.id()).isEqualTo(current.id());
        assertThat(resumed.fence()).isNotEqualTo(current.fence());
        var end = store.databaseNow();
        assertThat(store.finish(resumed,batch,HistoryAssessment.assess(resumed.window(),batch,end),
                end,end.plusSeconds(60),null)).isTrue();
        assertThat(store.coverage(next.id(),store.databaseNow(),null,10)).isEmpty();
        store.witness();
        assertThat(store.coverage(next.id(),store.databaseNow(),null,10)).singleElement()
                .extracting(HistoryStore.Report::disposition).isEqualTo(Disposition.EMPTY);
    }

    @Test
    void all50CorpusPerformanceAndExactIdentitySetsWithConcurrentLiveSql() throws Exception {
        var small = application.getBean(HistorySettings.class);
        var big = new HistorySettings(small.enabled(),small.fixtureEndpoint(),small.readBearer(),small.operatorBearer(),
                small.calendarFile(),small.calendarSha256(),small.fixtureExpiresAt(),small.referenceProvider(),
                small.fixtureBasis(),small.intervals(),small.maximumDays(),1440,small.maximumWindows(),small.maximumPlannedCandles(),small.workers(),
                small.requestsPerSecond(),small.attempts(),small.timeout(),small.lease(),small.pollDelay(),small.retention());
        var calendar = application.getBean(MarketCalendar.class);
        var productionPlanner = new HistoricalPlanner(application.getBean(com.zerored.sentinel.reference.ReferenceQueryService.class),
                calendar,big,java.time.Clock.systemUTC());
        assertThat(BENCH_DAYS).isBetween(7,366);
        int weekdays=(int)BENCH_START.datesUntil(FIRST).filter(date -> date.getDayOfWeek().getValue() <= 5).count();
        LocalDate minuteDate=BENCH_START.datesUntil(FIRST).filter(date -> date.getDayOfWeek().getValue() <= 5).findFirst().orElseThrow();
        var dailyPlan = new Plan(UUID.randomUUID(),Mode.FULL,BENCH_START,FIRST,Set.of(),Set.of(Interval.DAILY),knowledge,60);
        var minutes = new Plan(UUID.randomUUID(),Mode.FULL,minuteDate,minuteDate.plusDays(1),Set.of(),Set.of(Interval.MINUTE),knowledge,60);
        long planningStart = System.nanoTime();
        var dailyWindows = productionPlanner.plan(dailyPlan);
        var minuteWindows = productionPlanner.plan(minutes);
        int planned = (int)dailyWindows.stream().filter(w -> w.excluded() == null).count() + minuteWindows.size();
        var expiry = store.databaseNow().plusSeconds(600);
        store.submit(dailyPlan,dailyWindows,20_000,expiry);
        store.submit(minutes,minuteWindows,20_000,expiry);
        long schedulingNanos = System.nanoTime() - planningStart;
        long storageBefore = historicalBytes();
        var sent = new java.util.HashSet<UUID>();
        var journal = application.getBean(com.zerored.sentinel.market.store.MarketJournal.class);
        var liveLease = journal.claim(Scope.SYNTHETIC,UUID.randomUUID());
        var stream = journal.open(liveLease,1,1,UUID.randomUUID(),expiry);
        var identity = minuteWindows.getFirst().instrument();
        var liveBaseline = runLive(journal,stream,identity,1,150);
        String bootstrap = System.getenv("SENTINEL_HISTORY_IT_KAFKA");
        var broker = bootstrap == null ? null : new com.zerored.sentinel.market.store.HistoryLiveKafkaFixture(bootstrap,journal,liveLease);
        try (broker) {
            if (broker != null) { broker.start(); broker.awaitConfirmed(150); }
            int liveConfirmedDuringHistory = 0;
            int independentlyObserved = 0;
            var io = Executors.newSingleThreadExecutor();
            var liveOverlap = io.submit(() -> runLive(journal,stream,identity,151,150));
            var heap = java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            long heapPeak = heap.getUsed();
            long cpuStart = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
            long start = System.nanoTime();
            long sqlNanos = 0;
            int received = 0;
            int completed = 0;
            try {
                HistoryStore.Claim claim;
                while ((claim=store.claim(Duration.ofSeconds(30))) != null) {
                    var window = claim.window();
                    var rows = new ArrayList<Candle>();
                    for (var slot : window.slots()) {
                        // Constant verified OHLC relation, deliberately varied volume including zero.
                        var price = java.math.BigDecimal.valueOf(10_123L + (received % 100),2);
                        rows.add(new Candle(slot.stamp(),slot.stamp().atZone(EXCHANGE_ZONE).toOffsetDateTime().toString(),
                                new Values(price,price,price,price,received % 37)));
                        sent.add(UUID.nameUUIDFromBytes((claim.id()+"/"+slot.from()).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                        received++;
                    }
                    var now=store.databaseNow();
                    var batch=new Batch(rows,0,null,1L,"fixture-generated-v1","a".repeat(64));
                    long sqlStart=System.nanoTime();
                    assertThat(store.finish(claim,batch,HistoryAssessment.assess(window,batch,now),now,expiry,null)).isTrue();
                    sqlNanos += System.nanoTime()-sqlStart;
                    if (++completed%32 == 0) {
                        store.witness();
                        heapPeak=Math.max(heapPeak,java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
                    }
                }
                while (store.witness() != 0) { /* publish each bounded committed prefix */ }
                if (broker != null) liveConfirmedDuringHistory = broker.confirmed()-150;
            } finally {
                io.shutdown();
            }
            long elapsed=System.nanoTime()-start;
            long cpu=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuStart;
            var concurrent=liveOverlap.get();
            if (broker != null) {
                broker.awaitConfirmed(300);
                var observed = broker.independentlyObserved(300);
                assertThat(observed).containsExactlyInAnyOrderElementsOf(jdbc.query("SELECT id FROM "+SCHEMA
                            +".market_outbox WHERE acknowledged_at IS NOT NULL",(rs,i) -> rs.getObject(1,UUID.class)));
                assertThat(liveConfirmedDuringHistory).isPositive();
                assertThat(journal.backlog(Scope.SYNTHETIC).waiting()).isZero();
                independentlyObserved = observed.size();
            }
            journal.disarm(stream);
            assertThat(journal.release(liveLease)).isTrue();
            assertThat(completed).isEqualTo(planned).isEqualTo((weekdays+1)*50);
            assertThat(received).isEqualTo((weekdays+375)*50);
            assertThat(jdbc.query("SELECT v.id FROM " + SCHEMA + ".history_revision v JOIN " + SCHEMA
                            + ".history_job_window jw ON jw.window_id=v.result_id WHERE jw.job_id IN (?,?)",
                    (rs,i) -> rs.getObject(1,UUID.class),dailyPlan.id(),minutes.id())).containsExactlyInAnyOrderElementsOf(sent);
            var query = new ArrayList<Long>();
            var transforms = new ArrayList<Long>();
            var dailyQuery = new ArrayList<Long>();
            for (var window : minuteWindows) {
                long cut=System.nanoTime();
                var candles=store.read("kite-fixture",Basis.UNADJUSTED,Interval.MINUTE,window.listing(),
                        minuteDate,minuteDate.plusDays(1),store.databaseNow(),500);
                query.add(System.nanoTime()-cut);
                assertThat(candles).hasSize(375);
                long adjustStart=System.nanoTime();
                for (var row : candles) HistoryAdjustments.splitAdjusted(row,List.of(),row.referenceEdition(),
                        row.bucketTo(),knowledge);
                transforms.add(System.nanoTime()-adjustStart);
                long dailyRead=System.nanoTime();
                var daily=store.read("kite-fixture",Basis.UNADJUSTED,Interval.DAILY,window.listing(),
                        BENCH_START,FIRST,store.databaseNow(),400);
                dailyQuery.add(System.nanoTime()-dailyRead);
                assertThat(daily).hasSize(weekdays);
            }
            var metrics = new java.util.LinkedHashMap<String,Object>();
            metrics.put("instruments",50);
            metrics.put("dailyRangeCalendarDays",BENCH_DAYS);
            metrics.put("dailySessions",weekdays);
            metrics.put("minuteSessions",1);
            metrics.put("rows",received);
            metrics.put("committedIdentities",sent.size());
            metrics.put("windows",completed);
            metrics.put("initialOpenRequestBacklog",planned);
            metrics.put("sqlStageRowsPerSec",received * 1e9 / sqlNanos);
            metrics.put("corpusRowsPerSec",received * 1e9 / elapsed);
            metrics.put("elapsedMs",elapsed / 1e6);
            metrics.put("planningAndEnqueueMs",schedulingNanos / 1e6);
            metrics.put("sampledJvmHeapPeakBytes",heapPeak);
            metrics.put("jvmProcessCpuMs",cpu / 1e6);
            metrics.put("historyTablesAndIndexGrowthBytes",historicalBytes()-storageBefore);
            metrics.put("queryOneListing375RowsP95Ms",percentile(query,.95));
            metrics.put("queryOneListingDailyRangeP95Ms",percentile(dailyQuery,.95));
            metrics.put("adjust375RowsP95Ms",percentile(transforms,.95));
            metrics.put("liveSqlBaselineP95Ms",percentile(liveBaseline,.95));
            metrics.put("liveSqlOverlapP95Ms",percentile(concurrent,.95));
            metrics.put("liveSqlRowsPerTrial",150);
            metrics.put("liveKafkaAcknowledgedDuringHistory",liveConfirmedDuringHistory);
            metrics.put("liveKafkaIndependentlyObserved",independentlyObserved);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM "+SCHEMA+".market_observation",Integer.class)).isEqualTo(300);
            Path file=Path.of(System.getProperty("sentinel.history.metrics","target/snt03-performance.json"));
            Files.write(file,ReferenceFormat.mapper().writeValueAsBytes(metrics));
        }
    }

    private List<Long> runLive(com.zerored.sentinel.market.store.MarketJournal journal,
                               com.zerored.sentinel.market.MarketData.Stream stream,Instrument identity,int start,int count) {
        var stats=new ArrayList<Long>();
        var session=new com.zerored.sentinel.market.MarketData.SessionWindow(Phase.CONTINUOUS,FIRST_OPEN,
                FIRST_OPEN.plusSeconds(600),"fixture-nse-cash","v1","fixture-calendar-v1");
        var binding=new com.zerored.sentinel.market.MarketData.Binding(Long.parseLong(identity.token()),identity.company(),
                identity.issuer(),identity.security(),identity.listing(),identity.isin(),identity.symbol(),"fixture-finance",null);
        for (int i=start;i<start+count;i++) {
            var received=store.databaseNow();
            var quote=new com.zerored.sentinel.market.MarketData.Quote(binding.token(),12000+i,1,null,i,0,0,
                    null,null,null,null,FIRST_OPEN,FIRST_OPEN,List.of(),List.of());
            var coordinate=new com.zerored.sentinel.market.MarketData.Coordinate(stream,i,0);
            UUID id=UUID.nameUUIDFromBytes(("snt03-live-fixture/"+i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var row=new com.zerored.sentinel.market.MarketData.Observation(1,id,"NIFTY_50",Scope.SYNTHETIC,"KITE",
                    coordinate,binding,identity.referenceEdition(),"a".repeat(64),"fixture",received,received.plusSeconds(600),
                    quote,session,MarketNormalizer.digest(ReferenceFormat.mapper().writeValueAsBytes(quote)));
            long time=System.nanoTime();
            var receipt=new com.zerored.sentinel.market.MarketData.Receipt(id,coordinate,received,row,null,time,time,time);
            assertThat(journal.admit(stream.lease(),List.of(receipt),Duration.ofSeconds(3)).getFirst().observationId()).isEqualTo(id);
            stats.add(System.nanoTime()-time);
        }
        return stats;
    }

    private long historicalBytes() {
        return jdbc.queryForObject("""
                SELECT sum(pg_total_relation_size(format('%I.%I',schemaname,tablename)))::bigint FROM pg_tables
                WHERE schemaname=? AND tablename IN ('history_window','history_revision','history_result','history_job_window')
                """,Long.class,SCHEMA);
    }

    private static double percentile(List<Long> values,double quantile) {
        var sorted=values.stream().sorted().toList();
        return sorted.get((int)Math.ceil(quantile*values.size())-1)/1e6;
    }

    @Test
    void actualPostgresDeadlockAndConnectionTerminationPreserveExactCheckpoint() throws Exception {
        var job = plan(Mode.RECONCILE,Set.of(former),Set.of(Interval.FIVE_MINUTES),1,90);
        store.submit(job,planner.plan(job),20_000,store.databaseNow().plusSeconds(600));
        var claim = store.claim(Duration.ofSeconds(30));
        var batch = HistoryContractTest.decode(candles("105","107"));
        var at = store.databaseNow();
        var assessed = HistoryAssessment.assess(claim.window(),batch,at);
        var source = application.getBean(javax.sql.DataSource.class);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String expectedState : List.of("40P01","57P01")) {
                try (var held = source.getConnection()) {
                    held.setAutoCommit(false);
                    try (var setup = held.createStatement(); var lock = held.prepareStatement(
                            "SELECT id FROM " + SCHEMA + ".history_job WHERE id=? FOR UPDATE")) {
                        setup.execute("SET LOCAL deadlock_timeout='9s'");
                        int blocker;
                        try (var rows=setup.executeQuery("SELECT pg_backend_pid()")) { rows.next(); blocker=rows.getInt(1); }
                        lock.setObject(1,job.id());
                        try (var rows=lock.executeQuery()) { assertThat(rows.next()).isTrue(); }
                        var attempt=pool.submit(() -> catchThrowable(() -> store.finish(claim,batch,assessed,at,at.plusSeconds(600),null)));
                        Integer blocked=null;
                        long deadline=System.nanoTime()+Duration.ofSeconds(5).toNanos();
                        while (blocked == null && System.nanoTime()<deadline) {
                            blocked=jdbc.query("""
                                    SELECT pid FROM pg_stat_activity WHERE datname=current_database() AND ? = ANY(pg_blocking_pids(pid))
                                    """,(rs,i) -> rs.getInt(1),blocker).stream().findFirst().orElse(null);
                            if (blocked == null) Thread.sleep(20);
                        }
                        assertThat(blocked).isNotNull();
                        if ("40P01".equals(expectedState)) {
                            try (var trigger=held.prepareStatement("SELECT id FROM "+SCHEMA+".history_window WHERE id=? FOR UPDATE")) {
                                trigger.setObject(1,claim.id());
                                try (var rows=trigger.executeQuery()) { assertThat(rows.next()).isTrue(); }
                            }
                        } else {
                            assertThat(jdbc.queryForObject("SELECT pg_terminate_backend(?)",Boolean.class,blocked)).isTrue();
                        }
                        var failure=attempt.get(10,java.util.concurrent.TimeUnit.SECONDS);
                        assertThat(sqlState(failure)).isEqualTo(expectedState);
                    } finally {
                        held.rollback();
                    }
                }
                assertThat(store.status(job.id()).done()).isZero();
                assertThat(store.coverage(job.id(),store.databaseNow(),null,10)).isEmpty();
            }
        }
        // Repeat the same fenced commit, without fetching again. Its exact revision identities must survive.
        long recoveryStart=System.nanoTime();
        assertThat(store.finish(claim,batch,assessed,at,at.plusSeconds(600),null)).isTrue();
        store.witness();
        long recovery=System.nanoTime()-recoveryStart;
        Files.writeString(Path.of("target/snt03-faults.json"),ReferenceFormat.mapper().writeValueAsString(Map.of(
                "deadlockSqlState","40P01","terminatedSessionSqlState","57P01","retainedPayloadFenceCommitAndWitnessMs",recovery/1e6,
                "durableRowsAfterRecovery",2,"partialResultRows",0)));
        var rows=visible(former,store.databaseNow());
        assertThat(rows).extracting(Revision::id).containsExactlyElementsOf(assessed.accepted().stream()
                .map(row -> UUID.nameUUIDFromBytes((claim.id()+"/"+row.slot().from())
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))).toList());
    }

    @Test
    void futureStartAndSharedPendingWindowsDoNotDuplicateWorkAtCapacity() {
        var first=plan(Mode.RECONCILE,Set.of(successor),Set.of(Interval.FIVE_MINUTES),2,91);
        var date=FIRST.plusDays(1);
        var intent=new Plan(first.id(),first.mode(),date,date.plusDays(1),first.listings(),first.intervals(),knowledge,
                first.priority(),store.databaseNow().plusSeconds(90));
        store.submit(intent,planner.plan(intent),1,store.databaseNow().plusSeconds(600));
        assertThat(store.claim(Duration.ofSeconds(20))).isNull();
        assertThat(store.cancel(intent.id())).isTrue();

        var one = new Plan(UUID.randomUUID(),Mode.FULL,date,date.plusDays(1),Set.of(successor),
                Set.of(Interval.FIVE_MINUTES),knowledge,91);
        var two = new Plan(UUID.randomUUID(),Mode.INCREMENTAL,date,date.plusDays(1),one.listings(),
                one.intervals(),knowledge,91);
        store.submit(one,planner.plan(one),1,store.databaseNow().plusSeconds(600));
        store.submit(two,planner.plan(two),1,store.databaseNow().plusSeconds(600));
        var active = store.claim(Duration.ofSeconds(30));
        assertThat(active).isNotNull();
        assertThat(store.claim(Duration.ofSeconds(30))).isNull();
        assertThat(store.cancel(one.id())).isTrue();
        assertThat(store.active(active)).isTrue();
        assertThat(store.cancel(two.id())).isTrue();
        assertThat(store.active(active)).isFalse();
        store.retry(active,"ALL_OWNERS_CANCELLED",Duration.ZERO,true);
    }

    private static String sqlState(Throwable failure) {
        for (Throwable cause=failure; cause != null; cause=cause.getCause()) {
            if (cause instanceof org.springframework.transaction.TransactionSystemException transaction
                    && transaction.getApplicationException() != null) {
                String state=sqlState(transaction.getApplicationException());
                if (state != null) return state;
            }
            if (cause instanceof java.sql.SQLException sql) return sql.getSQLState();
        }
        return null;
    }

    private Plan plan(Mode mode,Set<UUID> ids,Set<Interval> intervals,int days,int priority) {
        return new Plan(UUID.randomUUID(),mode,FIRST,FIRST.plusDays(days),ids,intervals,knowledge,priority);
    }

    private List<Revision> visible(UUID listing,Instant cut) {
        return store.read("kite-fixture",Basis.UNADJUSTED,Interval.FIVE_MINUTES,listing,FIRST,FIRST.plusDays(1),cut,20);
    }

    private void awaitTechnicalReturn(String value,boolean corrected) throws InterruptedException {
        String counts="SELECT count(*) FROM "+SCHEMA+".calculation_revision r CROSS JOIN LATERAL "
                +"jsonb_array_elements(r.payload->'calculations') x WHERE r.family='technical' AND r.known_at IS NOT NULL "
                +"AND (r.predecessor IS NOT NULL)=? AND x#>>'{definition,key}'='simple_return' "
                +"AND abs((x->>'value')::numeric-?::numeric)<0.00000000000001";
        var until=System.nanoTime()+Duration.ofSeconds(20).toNanos();
        int found;
        do {
            found=jdbc.queryForObject(counts,Integer.class,corrected,value);
            if (found==0) Thread.sleep(80);
        } while (found==0&&System.nanoTime()<until);
        assertThat(found).as("automatic historical technical cut and expected return").isOne();
    }

    private void awaitBudget() throws Exception {
        Thread.sleep(370);
    }

    private void awaitCut(Instant above) throws Exception {
        for (int attempt=0; attempt<20 && !Instant.now().isAfter(above); attempt++) Thread.sleep(1);
    }

    private HttpResponse<String> request(String path,String method,String token,String payload) throws Exception {
        int port = ((ServletWebServerApplicationContext)application).getWebServer().getPort();
        var call = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/history" + path))
                .timeout(Duration.ofSeconds(5)).header("Authorization","Bearer " + token)
                .method(method,payload == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(payload));
        return http.send(call.build(),HttpResponse.BodyHandlers.ofString());
    }

    private static String body(String candles) { return "{\"status\":\"success\",\"data\":{\"candles\":[" + candles + "]}}"; }

    private static String candles(String first,String second) {
        return "[\"2026-12-14T09:15:00+05:30\"," + values(first) + "],"
                + "[\"2026-12-14T09:20:00+05:30\"," + values(second) + "]";
    }

    private static String values(String price) { return String.join(",",price,price,price,price,"0"); }

    private static String syntheticIsin() {
        String stem = "ZZ987654321";
        for (int digit = 0; digit <= 9; digit++) {
            String candidate = stem + digit;
            StringBuilder numbers = new StringBuilder();
            for (char item : candidate.toCharArray()) numbers.append(Character.digit(item,36));
            int sum = 0;
            for (int i = numbers.length()-1; i >= 0; i--) {
                int value = (numbers.charAt(i)-'0') * ((numbers.length()-1-i)%2 == 0 ? 1 : 2);
                sum += value > 9 ? value-9 : value;
            }
            if (sum%10 == 0) return candidate;
        }
        throw new AssertionError("ISIN fixture generation failed");
    }
}
