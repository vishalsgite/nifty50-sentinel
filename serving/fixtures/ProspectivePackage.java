package com.zerored.sentinel.market.store;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.market.FixtureBroker;
import com.zerored.sentinel.market.MarketRuntime;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.market.WireFixture.frame;
import static com.zerored.sentinel.market.WireFixture.packet;
import static com.zerored.sentinel.market.WireFixture.token;
import static com.zerored.sentinel.market.store.MarketQaSupport.now;
import static com.zerored.sentinel.market.store.MarketQaSupport.observed;
import static com.zerored.sentinel.market.store.PackagedIntelligenceFixture.await;
import static com.zerored.sentinel.market.store.PackagedIntelligenceFixture.putBenchmark;
import static org.assertj.core.api.Assertions.assertThat;

final class ProspectivePackage {
    private static final tools.jackson.databind.ObjectMapper JSON=new tools.jackson.databind.json.JsonMapper();

    static void exercise(Path files,MarketQaSupport seed,HttpClient http,String root,String operator,FixtureBroker.Socket wire,
                         String topic,Instant first,MarketRuntime runtime) throws Exception {
        var start=first.minusSeconds(1920);
        var evidence=JSON.createObjectNode();
        int events=0;
        for (int step=0;step<=34;step++) {
            var at=step==0?start:start.plusSeconds(step*60L-2);
            if (step==33) blockPrepare(seed,start.plusSeconds(33L*60));
            waitUntil(at);
            if (step<31) {
                // Keep warm-up inside the installed publisher backpressure budget.
                int previous=events;
                await(()->seed.journal.backlog(Scope.SYNTHETIC).acknowledged()>=previous,Duration.ofSeconds(10),"warm market drain");
            }
            assertThat(runtime.status().acquisition()).describedAs(runtime.status().toString()).isEqualTo("RUNNING");
            int count=step==34?49:50;
            byte[][] packets=new byte[count][];
            for (int i=0;i<count;i++) packets[i]=quote(i,step,at,0);
            wire.latest().emit(frame(packets));
            events+=count;
            if (step>=26) putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",at,
                    "revision",1,"indexPoints",index(step)));
            if (step>=32) {
                Instant decision=start.plusSeconds(step*60L);
                if (step==34) {
                    waitUntil(decision.plusMillis(250));
                    wire.latest().emit(frame(quote(49,step,at,0)));
                    events++;
                }
                if (step==33) interruptBeforePublication(seed,decision,evidence);
                var cut=issued(seed,decision);
                evidence.set("step"+step,cut);
                Files.write(files.resolve("prospective-progress-private.json"),JSON.writeValueAsBytes(evidence));
                int expected=step==34?49:50;
                assertThat(cut.path("jobs").valueStream()
                        .allMatch(j->j.path("result").path("modeledCount").asInt()==expected)).isTrue();
                if (step==32) {
                    var later=now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
                    wire.latest().emit(frame(quote(0,step,later,140)));
                    events++;
                    assertThat(issued(seed,decision)).isEqualTo(cut);
                }
            }
        }
        int offered=events;
        await(()->seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==offered,Duration.ofSeconds(30),"all market publications");
        var independent=observed(topic,offered);
        assertThat(independent).containsExactlyInAnyOrderElementsOf(seed.jdbc.query(
                "SELECT id FROM "+seed.table("market_observation"),(rs,n)->rs.getObject(1,UUID.class)));
        // Preserve the independent observation interval before retracting source eligibility.
        await(()->seed.jdbc.queryForObject("SELECT count(*) FROM "+seed.table("forecast_lane_outbox")+
                " WHERE kind='FORECAST' AND state='SENT'",Integer.class)==27,Duration.ofSeconds(30),
                "all forecast recipients before source withdrawal");
        var firstId=evidence.path("step32").path("cut").asString();
        var original=JSON.readTree(evidence.path("step32").path("body").asString());
        String anchor=original.path("rows").get(0).path("proof").path("revision").asString();
        var r=http.send(HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/fixture-evidence/MARKET/"+anchor))
                .header("Authorization","Bearer "+operator).DELETE().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(204);
        await(()->Boolean.TRUE.equals(seed.jdbc.queryForObject("SELECT revoked_at IS NOT NULL FROM "+
                seed.table("forecast_authority")+" WHERE id=?",Boolean.class,firstId)),Duration.ofSeconds(20),"cut revoked");
        assertThat(issued(seed,first)).isEqualTo(evidence.path("step32"));
        var resources=evidence.putObject("resources");
        var heap=Runtime.getRuntime();
        resources.put("javaHeapUsedBytes",heap.totalMemory()-heap.freeMemory());
        ProcessHandle.current().info().totalCpuDuration().ifPresent(cpu->resources.put("javaCpuMillis",cpu.toMillis()));
        resources.put("frozenStorageBytes",seed.jdbc.queryForObject("SELECT pg_total_relation_size(?::regclass)",
                Long.class,seed.table("prospective_forecast_input")));
        resources.put("forecastStorageBytes",seed.jdbc.queryForObject("SELECT pg_total_relation_size(?::regclass)",
                Long.class,seed.table("forecast_job")));
        evidence.put("accepted",offered).put("independentMarket",independent.size()).put("withdrawal",true)
                .put("futureMutationImmutable",true).put("schema",seed.schema);
        Files.write(files.resolve("prospective-private.json"),JSON.writeValueAsBytes(evidence));
        System.out.println("SNT11AR CUTS persisted, issued, and reconciled");
    }

    private static void blockPrepare(MarketQaSupport seed,Instant decision) {
        // Owned test schema only. The durable admission commits normally. Block the first
        // result commits until the controller can interrupt the warm worker.
        seed.jdbc.execute("""
                CREATE FUNCTION %1$s.fail_fixture_prepare() RETURNS trigger LANGUAGE plpgsql AS $body$
                BEGIN
                  IF NEW.state='PREPARED' AND EXISTS (SELECT 1 FROM %2$s p WHERE p.id=NEW.cut_id
                        AND p.decision='%3$s'::timestamptz) THEN
                    RAISE EXCEPTION 'isolated prospective recovery fixture' USING ERRCODE='40001';
                  END IF;
                  RETURN NEW;
                END
                $body$
                """.formatted(seed.schema,seed.table("prospective_forecast_input"),decision));
        seed.jdbc.execute("CREATE TRIGGER test_fixture_failure BEFORE UPDATE ON "+seed.table("forecast_job")+
                " FOR EACH ROW EXECUTE FUNCTION "+seed.schema+".fail_fixture_prepare()");
    }

    private static void interruptBeforePublication(MarketQaSupport seed,Instant decision,
                                                    tools.jackson.databind.node.ObjectNode evidence) throws Exception {
        var at=decision.atOffset(java.time.ZoneOffset.UTC);
        var jobs=seed.table("forecast_job");
        var input=seed.table("prospective_forecast_input");
        var count="SELECT count(*) FROM "+jobs+" j JOIN "+input+" p ON p.id=j.cut_id WHERE p.decision=?";
        await(()->seed.jdbc.queryForObject(count+" AND j.state='RUNNING'",Integer.class,at)>0,
                Duration.ofSeconds(16),"committed cut and held forecast result");
        assertThat(seed.jdbc.queryForObject(count+" AND j.visible_at IS NOT NULL",Integer.class,at)).isZero();
        // The isolated JVM has only the two private forecast worker subprocesses at this stage.
        // Windows can hide child command-line metadata from ProcessHandle.Info.
        var workers=ProcessHandle.current().children().toList();
        assertThat(workers).isNotEmpty();
        assertThat(workers.size()).isLessThanOrEqualTo(2);
        for (var worker:workers) {
            worker.descendants().forEach(ProcessHandle::destroyForcibly);
            worker.destroyForcibly();
        }
        evidence.put("interruptedWorkerProcesses",workers.size());
        seed.jdbc.execute("DROP TRIGGER test_fixture_failure ON "+jobs);
    }

    private static JsonNode issued(MarketQaSupport seed,Instant decision) throws InterruptedException {
        String input=seed.table("prospective_forecast_input"), jobs=seed.table("forecast_job");
        var t=decision.atOffset(java.time.ZoneOffset.UTC);
        await(()->seed.jdbc.queryForObject("""
                SELECT count(*) FROM %s j JOIN %s p ON p.id=j.cut_id WHERE p.decision=? AND j.visible_at IS NOT NULL
                """.formatted(jobs,input),Integer.class,t)==9,Duration.ofSeconds(43),"automatic nine horizon issuance: "+decision);
        return JSON.readTree(seed.jdbc.queryForObject("""
                SELECT json_build_object('cut',p.id,'body',p.body,'jobs',json_agg(json_build_object(
                    'id',j.id,'horizon',j.horizon,'visible',j.visible_at,'started',j.started_at,'scheduled',j.scheduled_at,
                    'attempt',j.attempt,'result',j.result,'digest',j.result_digest,'canonical',j.result::text,'state',j.state) ORDER BY j.horizon))::text
                FROM %s p JOIN %s j ON j.cut_id=p.id WHERE p.decision=? GROUP BY p.id,p.body
                """.formatted(input,jobs),String.class,t));
    }

    private static byte[] quote(int i,int step,Instant source,int extra) {
        var at=source.getEpochSecond();
        long volume=100_000L+step*(900L+4*i)+17L*step*step;
        return packet(token(i),at,at,price(i,step)+extra,3,volume,9,12,(i+step)%7);
    }

    private static int price(int i,int step) {
        return 11_000+317*i+(i==49?120_000:0)+(int)Math.round(12*Math.sin(.45*step+i*.32))
                +((i%7)-2)*step+(i%3)*(step%5);
    }

    private static BigDecimal index(int step) {
        return BigDecimal.valueOf(26_150_00L+step*19L+Math.round(125*Math.sin(step*.41)),2);
    }

    private static void waitUntil(Instant at) throws InterruptedException {
        while (now().isBefore(at)) Thread.sleep(2);
    }

    private ProspectivePackage() {}
}
