package com.zerored.sentinel.technical;

import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.time.Instant;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.*;

class TechnicalLedgerIT {
    @Test void replayCorrectionExplicitWitnessAndRestart() {
        var url=System.getenv("SENTINEL_INTELLIGENCE_IT_URL");
        if (!ReferenceFormat.matches(url,"jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{4,5}/sentinel_intelligence")) {
            throw new IllegalStateException("Use a dedicated loopback intelligence test database");
        }
        var schema="sentinel_t_"+UUID.randomUUID().toString().replace("-","");
        var settings=Map.<String,Object>of("spring.datasource.url",url,"spring.datasource.username",System.getenv("SENTINEL_INTELLIGENCE_IT_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_INTELLIGENCE_IT_PASSWORD"),"sentinel.storage.database","sentinel_intelligence",
                "sentinel.storage.schema",schema,"spring.main.banner-mode","off");
        UUID issuer=UUID.randomUUID(),id,nextId;
        Instant market,firstKnown;
        try(var context=start(settings)) {
            var ledger=context.getBean(CalculationLedger.class);
            var input=ledger.databaseNow();
            market=input.minusSeconds(60);
            var draft=new CalculationLedger.Draft("technical",issuer,"minute.v1",market,input,List.of("bar.v1"),
                    Map.of("test",123),null,input.plusSeconds(360));
            id=ledger.append(draft);
            assertThat(ledger.append(draft)).isEqualTo(id);
            assertThat(ledger.read("technical",issuer,"minute.v1",market,ledger.databaseNow())).isNull();
            assertThat(ledger.witness("technical")).isOne();
            firstKnown=ledger.read("technical",issuer,"minute.v1",market,ledger.databaseNow()).knownAt();
            var later=ledger.databaseNow();
            assertThatThrownBy(()->ledger.append(new CalculationLedger.Draft("technical",issuer,"minute.v1",market,later,
                    List.of("bar.v2"),Map.of("test",234),null,later.plusSeconds(360)))).isInstanceOf(IllegalArgumentException.class);
            nextId=ledger.append(new CalculationLedger.Draft("technical",issuer,"minute.v1",market,later,
                    List.of("bar.v2"),Map.of("test",234),id,later.plusSeconds(360)));
        }
        try(var context=start(settings)) {
            var ledger=context.getBean(CalculationLedger.class);
            assertThat(ledger.read("technical",issuer,"minute.v1",market,firstKnown)).isNull();
            assertThat(ledger.read("technical",issuer,"minute.v1",market,ledger.databaseNow()).id()).isEqualTo(id);
            assertThat(ledger.witness("technical")).isOne();
            var result=ledger.read("technical",issuer,"minute.v1",market,ledger.databaseNow());
            assertThat(result.id()).isEqualTo(nextId);
            assertThat(result.predecessor()).isEqualTo(id);
            assertThat(result.payload()).contains("234");
            assertThat(ledger.read("technical",issuer,"minute.v1",market,result.knownAt()).id()).isEqualTo(id);
        }
    }

    private static org.springframework.context.ConfigurableApplicationContext start(Map<String,Object> settings) {
        var boot=new SpringApplication(SentinelApplication.class);
        boot.setWebApplicationType(WebApplicationType.NONE);
        boot.addInitializers(c->c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-owned",settings)));
        return boot.run();
    }
}
