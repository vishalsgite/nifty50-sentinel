package com.zerored.sentinel.market.store;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import com.zerored.sentinel.market.FixtureBroker;
import com.zerored.sentinel.market.KiteCashDecoder;
import com.zerored.sentinel.market.MarketGateway;
import com.zerored.sentinel.market.MarketIntake;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.market.MarketSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static com.zerored.sentinel.market.store.MarketQaSupport.*;
import static org.assertj.core.api.Assertions.*;

class MarketCapacityIT {
    @TempDir Path files;

    public static void main(String[] args) throws Exception {
        var benchmark=new MarketCapacityIT();
        benchmark.files=Path.of(args[0]);
        java.nio.file.Files.createDirectories(benchmark.files);
        benchmark.fiveClosedLoopMeasuredWorkloads();
    }

    @Test
    void fiveClosedLoopMeasuredWorkloads() throws Exception {
        int limit = Integer.getInteger("sentinel.fixture.maximum-seconds",Integer.MAX_VALUE);
        var selection=java.util.Arrays.stream(System.getProperty("sentinel.fixture.rates",
                System.getProperty("sentinel.fixture.rate","0")).split(",")).mapToInt(Integer::parseInt).boxed().toList();
        assertThat(selection).allMatch(java.util.Set.of(0,50,100,250,500,1000)::contains);
        boolean continueRates=Boolean.getBoolean("sentinel.fixture.continue-rates");
        var failedRates=new ArrayList<Integer>();
        int sustained = Integer.getInteger("sentinel.fixture.sustained-seconds",75);
        assertThat(sustained).isBetween(75,420);
        int[][] plan = {{50,12},{100,12},{250,sustained},{500,60},{1000,12}};
        String mode=System.getProperty("sentinel.fixture.analytics","acquisition");
        assertThat(mode).isIn("acquisition","technical","technical-financial","technical-financial-history");
        try (var rig = new MarketQaSupport(files); var analytics=CapacityAnalytics.open(rig,files,mode)) {
            for (int[] entry : plan) {
                int seconds=entry[0]==250&&Boolean.getBoolean("sentinel.fixture.sustain-250")?entry[1]:Math.min(entry[1],limit);
                if (!selection.contains(0)&&!selection.contains(entry[0])) continue;
                try {
                    run(rig,entry[0],seconds,mode,analytics);
                } catch (AssertionError failed) {
                    if (!continueRates) throw failed;
                    failedRates.add(entry[0]);
                    System.out.println("SNT04R TRIAL FAILED "+mode+" "+entry[0]+" "+failed.getMessage());
                }
            }
            long startDrain=System.nanoTime();
            Map<String,Long> unfinished;
            Map<String,Long> pendingSources;
            int quietSamples=0;
            do {
                unfinished=workDispositions(rig);
                pendingSources=pendingSources(rig);
                boolean pending=unfinished.get("ready")+unfinished.get("leased")>0
                        ||pendingSources.values().stream().anyMatch(count -> count>0);
                quietSamples=pending?0:quietSamples+1;
                if (quietSamples==2) break;
                Thread.sleep(250);
            } while (System.nanoTime()-startDrain<TimeUnit.SECONDS.toNanos(12));
            System.out.println("SNT04RC DRAIN "+ReferenceFormat.mapper().writeValueAsString(Map.of(
                    "mode",mode,"elapsedMs",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-startDrain),
                    "dispositions",unfinished,"pendingSources",pendingSources,"quietSamples",quietSamples,
                    "analyticalState",analytics.stateCounters())));
        }
        assertThat(failedRates).as("matched workload rates with incomplete reconciliation").isEmpty();
    }

    private void run(MarketQaSupport rig,int rate,int seconds,String mode,CapacityAnalytics analytics) throws Exception {
        String topic = newTopic("rate" + rate);
        var probe = new Probe();
        var publisherStop = new AtomicBoolean();
        var readerStop = new AtomicBoolean();
        var exception = new AtomicReference<Throwable>();
        var gatewayRef = new AtomicReference<MarketGateway>();
        var opts = FixtureBroker.options(1);
        var bss = new FixtureBroker.Bss(CLOCK,"sentinel",1,new FixtureBroker.AllocationGroup(2));
        bss.useSession(rig.stream.sessionId());
        var socket = new FixtureBroker.Socket();
        Instant start = now();
        var normalizer = new MarketNormalizer(new KiteCashDecoder(65_536,250),calendar(rig.roster,start),Duration.ofSeconds(2));
        var buffers = new MarketSettings.Buffers(65_536,250,256,128,Duration.ofMillis(12),
                Duration.ofSeconds(3),Duration.ofSeconds(2),Duration.ofSeconds(30));

        var lease = rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID());
        // The fixture's first recorded process is retired before the first measured gateway.
        if (lease == null) {
            rig.journal.disarm(rig.stream);
            assertThat(rig.journal.release(rig.lease)).isTrue();
            lease = rig.journal.claim(Scope.SYNTHETIC,UUID.randomUUID());
        }
        assertThat(lease).isNotNull();

        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
             var sink = sink(topic,topic);
             var intake = new MarketIntake(rig.journal,lease,normalizer,buffers,new MarketIntake.Witness(){
                 @Override public void decoded(Receipt r) { probe.decoded(r); }
                 @Override public void beforeCommit(List<Receipt> batch,long at) { probe.beforeCommit(batch,at); }
                 @Override public void committed(Result r,long at) { probe.committed(r,at); gatewayRef.get().committed(r); }
                 @Override public void retry() { probe.retries.incrementAndGet(); }
                 @Override public void unreconciled(List<Receipt> rows) { probe.lost.addAndGet(rows.size()); }
             })) {
            var gateway = new MarketGateway(lease,rig.journal,bss,FixtureBroker.authority("sentinel",1),socket,() -> rig.roster,
                    frame -> {
                        probe.presented(frame);
                        return intake.offer(frame);
                    },opts,new MarketGateway.Grant("fixture-performance","demo-fixture",start.plusSeconds(900),Duration.ofHours(1),true),CLOCK);
            gatewayRef.set(gateway);
            var outbox = new MarketOutbox(rig.journal,lease,sink,128,CLOCK,() -> true,probe);
            var worker = threads.submit(() -> {
                try {
                    while (!publisherStop.get()) {
                        var outcome = outbox.publishOnce();
                        if (outcome.status() != MarketOutbox.Status.CONFIRMED) Thread.sleep(15);
                    }
                } catch (Throwable failure) { exception.compareAndSet(null,failure); }
            });
            var poll = threads.submit(() -> {
                try (var consumer = reader(topic)) {
                    while (!readerStop.get()) {
                        for (var event : consumer.poll(Duration.ofMillis(20))) {
                            var header = event.headers().lastHeader("sentinel-observation-id");
                            UUID id = UUID.fromString(new String(header.value(),java.nio.charset.StandardCharsets.US_ASCII));
                            probe.kafkaReader.putIfAbsent(id,System.nanoTime());
                            probe.kafkaCount.incrementAndGet();
                        }
                    }
                } catch (Throwable failure) { exception.compareAndSet(null,failure); }
            });
            var controller = threads.submit(() -> {
                try {
                    while (!publisherStop.get()) {
                        gateway.cycle();
                        Thread.sleep(25);
                    }
                } catch (Throwable failure) { exception.compareAndSet(null,failure); }
            });

            try {
                await(() -> gateway.health().dispatched() == 50,Duration.ofSeconds(10),"all-50 dispatch");
                long lagSeconds=Long.getLong("sentinel.fixture.market-lag-seconds",0L);
                long warmSecond=now().getEpochSecond()-lagSeconds;
                byte[][] warm = new byte[50][];
                for (int i=0;i<50;i++) warm[i]=packet(token(i),warmSecond,warmSecond,12500,1,100,11,16,0);
                probe.emit(socket.latest(),frame(warm),System.nanoTime(),0,50,true);
                await(() -> probe.kafkaReader.size()>=50 && gateway.health().firstObserved()==50,
                        Duration.ofSeconds(12),"fixture warmup");
                analytics.beginConcurrentSources();
                var startMeter = resource();
                long sqlBytesBefore = sqlBytes(rig);
                int offered = rate * seconds;
                int scheduledDuplicates = 0;
                long frameNo=1;
                int cursor=0;
                byte[] prior = null;
                long begin = System.nanoTime();
                long epoch=now().getEpochSecond()-lagSeconds;
                long step = 1_000_000_000L/rate;
                while (cursor < offered) {
                    int n = Math.min(offered-cursor, 1+(int) (frameNo % 7));
                    long due = begin + (cursor+n-1)*step;
                    while (System.nanoTime()<due) LockSupport.parkNanos(due-System.nanoTime());
                    byte[][] packets = new byte[n][];
                    int offset=cursor;
                    for(int i=0;i<n;i++,cursor++){
                        if (prior != null && cursor%13==0) {
                            packets[i]=prior;
                            scheduledDuplicates++;
                        } else {
                            int slot = cursor%5<3 ? cursor%7 : (cursor*37)%50;
                            long second = epoch - 3 + cursor/rate - (cursor%11==0 ? 1 : 0);
                            packets[i] = packet(token(slot),second,second,12500+cursor%600,1+cursor%6,
                                    200+cursor*2L,50+cursor%100,33+cursor%83,cursor%19);
                            prior = packets[i];
                        }
                    }
                    frameNo++;
                    probe.emit(socket.latest(),frame(packets),begin + offset*step,step,n,false);
                    probe.heapPeak.accumulateAndGet(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory(),Math::max);
                }
                long offeredUntil = System.nanoTime();
                int acceptedExpected = offered-scheduledDuplicates;
                List<Timing> data;
                long drainDeadline = System.nanoTime()+Duration.ofSeconds(30).toNanos();
                do {
                    data = probe.measurement();
                    if (data.size()==offered && probe.kafkaCount.get()>=acceptedExpected+50
                            && data.stream().filter(x -> x.disposition==Disposition.ACCEPTED).allMatch(x -> x.cross!=0L)) break;
                    Thread.sleep(40);
                } while (System.nanoTime() < drainDeadline && exception.get()==null);
                long drained = System.nanoTime();
                var endMeter = resource();
                var accepted = data.stream().filter(p -> p.disposition==Disposition.ACCEPTED).toList();
                long duplicates = data.stream().filter(p -> p.disposition==Disposition.DUPLICATE).count();
                long rejected = data.stream().filter(p -> p.disposition==Disposition.REJECTED).count();
                long missing = offered - data.size();
                var expectedIds = probe.timings.values().stream().filter(p -> p.disposition==Disposition.ACCEPTED)
                        .map(t -> t.id).collect(java.util.stream.Collectors.toSet());
                var written = List.copyOf(rig.jdbc.query("SELECT id FROM " + rig.table("market_receipt")
                        + " WHERE owner_id=? AND disposition='ACCEPTED'",(rs,i) -> rs.getObject(1,UUID.class),
                        lease.owner()));
                int sideMissing = 0;
                for (UUID id : expectedIds) if (!probe.kafkaReader.containsKey(id)) sideMissing++;
                var times = new HashMap<String,Object>();
                times.put("scheduledToEmit",stats(data,t->t.emitted-t.scheduled));
                times.put("emitToReceive",stats(data,t->t.received-t.emitted));
                times.put("offeredToReceive", stats(data,t-> t.received-t.scheduled));
                times.put("receiveToNormalizeStart",stats(data,t -> t.normalizeStart-t.received));
                times.put("normalize",stats(data,t -> t.decoded-t.normalizeStart));
                times.put("normalizeToSqlStart",stats(data,t -> t.sqlStart-t.decoded));
                times.put("sqlTransaction",stats(accepted,t -> t.sqlCommit-t.sqlStart));
                times.put("receiveToSql",stats(accepted,t -> t.sqlCommit-t.received));
                times.put("sqlToKafkaAck",stats(accepted,t -> t.kafka-t.sqlCommit));
                times.put("receiveToKafkaObserver",stats(accepted,t -> probe.kafkaReader.getOrDefault(t.id,0L)-t.received));
                times.put("receiveToBoth",stats(accepted,t -> t.cross-t.received));
                times.put("receiveToIndependentBoth",stats(accepted,t -> t.cross==0L || !probe.kafkaReader.containsKey(t.id)
                        ? -1L : Math.max(t.cross,probe.kafkaReader.get(t.id))-t.received));
                var results = new HashMap<String,Object>();
                results.put("rate",rate);
                results.put("mode",mode);
                results.put("sourceLagSeconds",lagSeconds);
                results.put("historyRevisions",rig.jdbc.queryForObject("SELECT count(*) FROM "+rig.table("history_revision"),Long.class));
                results.put("activeCalculationWork",rig.jdbc.queryForObject("SELECT count(*) FROM "+rig.table("calculation_work")
                        +" WHERE terminal IS NULL",Long.class));
                results.put("terminalCalculationWork",rig.jdbc.queryForObject("SELECT count(*) FROM "+rig.table("calculation_work")
                        +" WHERE terminal IS NOT NULL",Long.class));
                results.put("witnessedCalculationRevisions",rig.jdbc.queryForList("SELECT family,count(*) AS revisions,"
                        +"count(DISTINCT subject) AS subjects FROM "+rig.table("calculation_revision")+" WHERE known_at IS NOT NULL GROUP BY family"));
                results.put("seconds",seconds);
                results.put("offered",offered);
                results.put("scheduledDuplicates",scheduledDuplicates);
                results.put("actualOfferedPerSec",Math.round(offered*1e9/(offeredUntil-begin)));
                results.put("received",data.size());
                results.put("packetsPresentedToIntake",probe.admittedToIntake.get());
                results.put("decodedWithScheduledCoordinate",probe.timings.values().stream().filter(t->!t.warm).count());
                results.put("gatewayWithheldFrames",gateway.health().withheldFrames());
                results.put("gatewayUnqueuedFrames",gateway.health().unqueuedFrames());
                results.put("workDispositions",workDispositions(rig));
                results.put("rejectionReasons",rig.jdbc.queryForList("SELECT reason,count(*) AS count FROM "+rig.table("market_receipt")
                        +" WHERE owner_id=? AND disposition='REJECTED' GROUP BY reason ORDER BY reason",lease.owner()));
                results.put("accepted",accepted.size());
                results.put("duplicates",duplicates);
                results.put("rejected",rejected);
                results.put("missing",missing);
                results.put("unreconciled",probe.lost.get());
                results.put("unseenKafkaIds",sideMissing);
                results.put("extraPhysicalKafka",probe.kafkaCount.get()-probe.kafkaReader.size());
                results.put("peakQueuedFrames",intake.peakQueuedFrames());
                results.put("peakDurablePublicationBacklog",probe.peakBacklog.get());
                results.put("terminalIntakeBacklog",intake.backlog());
                results.put("retryBatches",probe.retries.get());
                results.put("drainMs",TimeUnit.NANOSECONDS.toMillis(drained-offeredUntil));
                results.put("heapPeakMiB",probe.heapPeak.get()/(1024*1024));
                results.put("processCpuMs",TimeUnit.NANOSECONDS.toMillis(endMeter.cpu()-startMeter.cpu()));
                results.put("gcCount",endMeter.gcCount()-startMeter.gcCount());
                results.put("gcMs",endMeter.gcMs()-startMeter.gcMs());
                results.put("sqlObservationRelationDeltaBytes",sqlBytes(rig)-sqlBytesBefore);
                results.put("kafkaTopicLogBytes",kafkaBytes(topic));
                results.put("milliseconds",times);
                results.put("controlErrors",exception.get()==null ? 0 : 1);
                results.put("terminalPublicationBacklog",rig.journal.backlog(Scope.SYNTHETIC).waiting());
                System.out.println("SNT02 CAPACITY " + ReferenceFormat.mapper().writeValueAsString(results));

                assertThat(exception.get()).isNull();
                assertThat(written).containsExactlyInAnyOrderElementsOf(expectedIds);
                assertThat(probe.kafkaReader.keySet()).containsExactlyInAnyOrderElementsOf(expectedIds);
                assertThat(accepted.size()+duplicates+rejected+missing).isEqualTo(offered);
                assertThat(probe.kafkaCount.get()).isEqualTo(expectedIds.size());
                assertThat(probe.lost.get()).isZero();
                assertThat(missing).isZero();
                assertThat(rejected).isZero();
                assertThat(duplicates).isEqualTo(scheduledDuplicates);
            } finally {
                gateway.stopReceipt();
                intake.close();
                gateway.stop();
                await(() -> gateway.health().state()==MarketGateway.State.STOPPED,Duration.ofSeconds(8),"graceful gateway release");
                publisherStop.set(true);
                readerStop.set(true);
                waitFor(worker);
                waitFor(controller);
                waitFor(poll);
            }
        }
    }

    private static void waitFor(Future<?> task) throws Exception { task.get(12,TimeUnit.SECONDS); }
    private static void await(java.util.function.BooleanSupplier check,Duration timeout,String reason) throws Exception {
        long end = System.nanoTime()+timeout.toNanos();
        while (!check.getAsBoolean() && System.nanoTime()<end) Thread.sleep(20);
        assertThat(check.getAsBoolean()).describedAs(reason).isTrue();
    }

    private static Map<String,Number> stats(List<Timing> data,java.util.function.ToLongFunction<Timing> span) {
        long[] values = data.stream().mapToLong(span).filter(x->x>=0).sorted().toArray();
        if (values.length==0) return Map.of("n",0,"missingStage",data.size());
        return Map.of("n",values.length,"p50",percentile(values,.50),"p95",percentile(values,.95),
                "p99",percentile(values,.99),"max",values[values.length-1]/1e6,"missingStage",data.size()-values.length);
    }

    private static long sqlBytes(MarketQaSupport rig) {
        return rig.jdbc.queryForObject("SELECT pg_total_relation_size(?::regclass)",Long.class,rig.table("market_observation"));
    }

    private static long kafkaBytes(String topic) throws Exception {
        try (var admin = Admin.create(Map.of("bootstrap.servers",bootstrap(),"default.api.timeout.ms","8000","request.timeout.ms","4000"))) {
            var nodes = admin.describeCluster().nodes().get(8,TimeUnit.SECONDS).stream()
                    .map(org.apache.kafka.common.Node::id).toList();
            var descriptions = admin.describeLogDirs(nodes).allDescriptions().get(8,TimeUnit.SECONDS);
            return descriptions.values().stream().flatMap(broker -> broker.values().stream())
                    .flatMap(dir -> dir.replicaInfos().entrySet().stream()).filter(replica -> replica.getKey().topic().equals(topic))
                    .mapToLong(replica -> replica.getValue().size()).sum();
        }
    }

    private static double percentile(long[] values,double p) { return values[(int)Math.ceil(p*values.length)-1]/1e6; }

    private record Resource(long cpu,long gcCount,long gcMs) {}
    private static Resource resource() {
        var os = (com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        return new Resource(os.getProcessCpuTime(),collectors.stream().mapToLong(g->Math.max(0,g.getCollectionCount())).sum(),
                collectors.stream().mapToLong(g->Math.max(0,g.getCollectionTime())).sum());
    }

    private static Map<String,Long> pendingSources(MarketQaSupport rig) {
        return rig.jdbc.queryForObject("""
                WITH active AS (SELECT kind FROM %1$s.calculation_dispatch_grant WHERE until_at>clock_timestamp())
                SELECT
                    (SELECT count(*) FROM %1$s.market_outbox
                        WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL AND NOT live_calculation_checked
                          AND EXISTS(SELECT 1 FROM active WHERE kind='LIVE')) AS live_pending,
                    (SELECT count(*) FROM %1$s.market_outbox
                        WHERE scope='SYNTHETIC' AND durable_seen_at IS NOT NULL AND NOT price_calculation_checked
                          AND EXISTS(SELECT 1 FROM active WHERE kind='PRICE')) AS price_pending,
                    (SELECT count(*) FROM %1$s.history_result r
                        WHERE disposition='COMPLETE' AND calculation_enqueued_at IS NULL AND retain_until>clock_timestamp()
                          AND EXISTS(SELECT 1 FROM active WHERE kind='HISTORY')
                          AND EXISTS(SELECT 1 FROM %1$s.history_revision v
                            JOIN %1$s.reference_edition e ON e.id=v.reference_edition WHERE v.result_id=r.window_id
                              AND v.provider='kite-fixture' AND v.basis='UNADJUSTED' AND e.scope='SYNTHETIC'
                              AND (e.approved_until IS NULL OR e.approved_until>clock_timestamp()))) AS history_pending,
                    (SELECT count(*) FROM %1$s.history_window WHERE state<>'DONE' AND available_at<=clock_timestamp()
                          AND EXISTS(SELECT 1 FROM active WHERE kind='HISTORY')) AS historical_intake,
                    (SELECT count(*) FROM %1$s.financial_filing
                        WHERE source='synthetic-capacity' AND calculation_enqueued_at IS NULL
                          AND available_upper<=clock_timestamp() AND retain_until>clock_timestamp()
                          AND EXISTS(SELECT 1 FROM active WHERE kind='FINANCIAL')) AS filing_pending,
                    (SELECT count(*) FROM %1$s.calculation_revision
                        WHERE known_at IS NULL AND publication_abandoned_at IS NULL AND retain_until>clock_timestamp()) AS unwitnessed
                """.formatted(rig.schema),(rs,i)->Map.of("live",rs.getLong("live_pending"),
                "price",rs.getLong("price_pending"),"history",rs.getLong("history_pending"),
                "historyIntake",rs.getLong("historical_intake"),"financial",rs.getLong("filing_pending"),
                "unwitnessed",rs.getLong("unwitnessed")));
    }

    private static Map<String,Long> workDispositions(MarketQaSupport rig) {
        return rig.jdbc.queryForObject("""
                SELECT count(*) FILTER(WHERE terminal IS NULL AND available_at<=clock_timestamp()
                            AND (lease_until IS NULL OR lease_until<=clock_timestamp())) AS ready,
                       count(*) FILTER(WHERE terminal IS NULL AND available_at>clock_timestamp()
                            AND (lease_until IS NULL OR lease_until<=clock_timestamp())) AS future,
                       count(*) FILTER(WHERE terminal IS NULL AND lease_until>clock_timestamp()) AS leased,
                       count(*) FILTER(WHERE terminal IS NOT NULL) AS terminal
                FROM %s
                """.formatted(rig.table("calculation_work")),(rs,i)->Map.of("ready",rs.getLong("ready"),
                "future",rs.getLong("future"),"leased",rs.getLong("leased"),"terminal",rs.getLong("terminal")));
    }

    private record FrameCoordinate(long transportEpoch,long frame) {}
    private record SourcePlan(long first,long step,int count,boolean warm,long emitted) {}
    private static final class Timing {
        final UUID id;
        final long scheduled, emitted, received, normalizeStart, decoded;
        final boolean warm;
        volatile Disposition disposition;
        volatile long sqlStart, sqlCommit, kafka, cross;
        Timing(Receipt row,SourcePlan plan) {
            id=row.id();
            scheduled=plan.first()+row.delivery().packet()*plan.step();
            emitted=plan.emitted();
            warm=plan.warm();
            received=row.ingressNanos();
            normalizeStart=row.normalizationStartNanos();
            decoded=row.decodedNanos();
        }
    }

    private static final class Probe implements MarketOutbox.Witness {
        final Map<FrameCoordinate,SourcePlan> source = new ConcurrentHashMap<>();
        final ThreadLocal<SourcePlan> emitting = new ThreadLocal<>();
        final Map<UUID,Timing> timings = new ConcurrentHashMap<>();
        final Map<UUID,Long> kafkaReader = new ConcurrentHashMap<>();
        final AtomicInteger kafkaCount = new AtomicInteger(), retries = new AtomicInteger(), lost = new AtomicInteger();
        final AtomicLong admittedToIntake=new AtomicLong();
        final AtomicLong durable = new AtomicLong(), cross = new AtomicLong(), peakBacklog = new AtomicLong(), heapPeak = new AtomicLong();

        void emit(FixtureBroker.Socket.Link link,byte[] data,long scheduled,long step,int count,boolean warm) {
            emitting.set(new SourcePlan(scheduled,step,count,warm,System.nanoTime()));
            try {
                // The fixture socket delivers this injected frame on the emitter's thread.
                link.emit(data);
            } finally {
                emitting.remove();
            }
        }

        void presented(MarketNormalizer.Frame frame) {
            var plan=emitting.get();
            if(plan==null)return;
            source.put(new FrameCoordinate(frame.admission().stream().epoch(),frame.sequence()),plan);
            if(!plan.warm())admittedToIntake.addAndGet(plan.count());
        }

        void decoded(Receipt row) {
            var delivery=row.delivery();
            var plan=source.get(new FrameCoordinate(delivery.stream().epoch(),delivery.frame()));
            if (plan!=null) timings.put(row.id(),new Timing(row,plan));
        }
        void beforeCommit(List<Receipt> batch,long at) {
            for(var row:batch){ var timing=timings.get(row.id()); if(timing!=null) timing.sqlStart=at; }
        }
        void committed(Result result,long at) {
            var timing=timings.get(result.receipt().id());
            if(timing!=null){
                timing.sqlCommit=at;
                timing.disposition=result.disposition();
            }
            if(result.disposition()==Disposition.ACCEPTED)
                peakBacklog.accumulateAndGet(durable.incrementAndGet()-cross.get(),Math::max);
        }
        @Override public void kafkaAcknowledged(List<MarketOutbox.Delivery> events,long at) {
            for(var event:events){ var timing=timings.get(event.id()); if(timing!=null) timing.kafka=at; }
        }
        @Override public void fullyVisible(List<MarketOutbox.Delivery> events,long at) {
            cross.addAndGet(events.size());
            for(var event:events){ var timing=timings.get(event.id()); if(timing!=null) timing.cross=at; }
        }
        List<Timing> measurement(){return timings.values().stream().filter(t->!t.warm&&t.disposition!=null).toList();}
    }
}
