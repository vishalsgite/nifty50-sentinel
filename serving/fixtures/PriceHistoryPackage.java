package com.zerored.sentinel.market.store;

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
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.market.WireFixture.frame;
import static com.zerored.sentinel.market.WireFixture.packet;
import static com.zerored.sentinel.market.WireFixture.token;
import static com.zerored.sentinel.market.store.MarketQaSupport.now;
import static com.zerored.sentinel.market.store.MarketQaSupport.observed;
import static com.zerored.sentinel.market.store.PackagedIntelligenceFixture.await;
import static com.zerored.sentinel.market.store.PackagedIntelligenceFixture.putBenchmark;
import static org.assertj.core.api.Assertions.assertThat;

final class PriceHistoryPackage {
    private static final String URL="/api/private/v1/operational-qualification/price-history?decision=";
    private static final int[] CASH={10000,10120,9995,10105,10080,10112,10012};
    private static final int[] INDEX={25000,24910,25003,24877,24912,24995,25103};

    static void exercise(Path files, MarketQaSupport seed, HttpClient http, String root, String reader, String operator,
                         FixtureBroker.Socket wire, String topic, Instant decision) throws Exception {
        var evidence=ReferenceFormat.mapper().createObjectNode();
        var latest=wire.latest();
        UUID lastIndex=null;
        for (int step=0;step<CASH.length;step++) {
            var source=decision.minusSeconds(302L-step*60L);
            while (now().isBefore(source)) Thread.sleep(1);
            int count=step==6?49:50; // The remaining listing is deliberately received after the second decision.
            byte[][] packets=new byte[count][];
            for (int i=0;i<count;i++) packets[i]=quote(source,step,i);
            latest.emit(frame(packets));
            if (step<6) lastIndex=putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",source,"revision",1,
                    "indexPoints",INDEX[step]));
            if (step==5) {
                while (!now().isAfter(decision)) Thread.sleep(1);
                var normal=read(http,root,reader,decision,200);
                assertThat(normal.path("disposition").asString()).describedAs(normal.toString()).isEqualTo("COMPLETE");
                evidence.set("complete",normal);
                assertThat(normal.path("companies").size()).isEqualTo(50);
                assertThat(read(http,root,"wrong",decision,401)).isNull();
                assertThat(read(http,root,reader,decision.plusSeconds(60),400)).isNull();
            }
        }
        var second=decision.plusSeconds(60);
        while (!now().isAfter(second)) Thread.sleep(1);
        latest.emit(frame(quote(second.minusSeconds(2),6,49)));
        putBenchmark(http,root,operator,Map.of("interval","MINUTE","marketAt",second.minusSeconds(2),"revision",1,
                "indexPoints",INDEX[6]));
        await(() -> seed.journal.backlog(Scope.SYNTHETIC).acknowledged()==350,
                Duration.ofSeconds(45),"all quote publications");
        var same=observed(topic,350);
        assertThat(same).containsExactlyInAnyOrderElementsOf(seed.jdbc.query(
                "SELECT id FROM "+seed.table("market_observation"),(rs,n)->rs.getObject(1,UUID.class)));
        var secondView=read(http,root,reader,second,200);
        assertThat(secondView.path("disposition").asString()).isEqualTo("PARTIAL");
        assertThat(secondView.path("benchmark").path("samples").get(5).path("status").asString())
                .isEqualTo("NO_EXACT_WITNESSED_INDEX");
        var late=seed.roster.authorized().get(token(49));
        var lateRow=company(secondView,late.listingId());
        assertThat(lateRow.path("samples").get(5).path("status").asString()).isEqualTo("NO_EXACT_WITNESSED_QUOTE");
        evidence.set("late",secondView);

        var member=seed.roster.authorized().get(token(0));
        var first=company(evidence.path("complete"),member.listingId());
        var id=first.path("samples").get(5).path("revision").asString();
        var withdraw=http.send(HttpRequest.newBuilder(URI.create(root+"/api/v1/technical/fixture-evidence/MARKET/"+id))
                .header("Authorization","Bearer "+operator).DELETE().build(),HttpResponse.BodyHandlers.ofString());
        assertThat(withdraw.statusCode()).isEqualTo(204);
        var correction=new java.util.HashMap<String,Object>(Map.of("interval","MINUTE","marketAt",decision.minusSeconds(2),
                "revision",2,"predecessor",lastIndex));
        putBenchmark(http,root,operator,correction);
        var corrected=read(http,root,reader,decision,200);
        assertThat(company(corrected,member.listingId()).path("samples").get(5).path("status").asString())
                .isEqualTo("QUOTE_REVISED_OR_WITHDRAWN");
        assertThat(corrected.path("benchmark").path("samples").get(5).path("status").asString())
                .isEqualTo("INDEX_REVISED_OR_WITHDRAWN");
        evidence.set("withdrawal",corrected);
        evidence.put("journalAndKafka",same.size());
        Files.write(files.resolve("history-private.json"),ReferenceFormat.mapper().writeValueAsBytes(evidence));
    }

    static void reopened(Path files, HttpClient http, String root, String reader, Instant decision) throws Exception {
        var old=ReferenceFormat.mapper().readTree(Files.readAllBytes(files.resolve("history-private.json")));
        var restarted=read(http,root,reader,decision,200);
        for (String key:java.util.List.of("benchmark","companies","decision","disposition","edition")) {
            assertThat(restarted.path(key)).isEqualTo(old.path("withdrawal").path(key));
        }
        System.out.println("SNT11A PRICE HISTORY: exact source IDs, two cuts, withdrawal and restart");
    }

    private static byte[] quote(Instant source,int step,int index) {
        long time=source.getEpochSecond();
        return packet(token(index),time,time,CASH[step]+index,3,150+step,9,12,0);
    }

    private static JsonNode company(JsonNode state,UUID listing) {
        for (var row:state.path("companies")) if (listing.toString().equals(row.path("listing").asString())) return row;
        throw new AssertionError("Expected authenticated roster member");
    }

    private static JsonNode read(HttpClient http,String root,String reader,Instant decision,int status) throws Exception {
        var request=HttpRequest.newBuilder(URI.create(root+URL+decision)).header("Authorization","Bearer "+reader)
                .timeout(Duration.ofSeconds(15)).GET().build();
        var response=http.send(request,HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(status);
        return status==200?ReferenceFormat.mapper().readTree(response.body()):null;
    }

    private PriceHistoryPackage() {}
}
