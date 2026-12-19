package com.zerored.sentinel.intelligence.gmie;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AnchorPolicyTest {
    @Test void inclusiveAgeExclusiveKnowledgeAndSession() {
        var at=Instant.parse("2026-01-01T10:00:00Z");
        var policy=new AnchorPolicy(5,15);
        for (var h:ForecastHorizon.values()) {
            var cut=new CompanyIntelligence.Cut(CompanyIntelligence.Profile.MARKET_ONLY,at,at.plusSeconds(2),h);
            int seconds=switch (h) {case M1,M3,M5->5; default->15;};
            var trade=at.minusSeconds(seconds);
            for (var time:java.util.List.of(trade,trade.minusNanos(1000))) {
                var price=new CompanyIntelligence.Price(null,100,trade,time,at.minusSeconds(1),"fixture",at.plusSeconds(10),
                        at.minusSeconds(100),at);
                assertThat(policy.status(cut,price)).isEqualTo(time.equals(trade)?"ELIGIBLE":"STALE");
            }
            for (int i=0;i<3;i++) {
                var price=new CompanyIntelligence.Price(null,100,trade,trade,at.plusSeconds(i),"fixture",at.plusSeconds(10),
                        at.minusSeconds(100),i==1?at.minusSeconds(1):at);
                assertThat(policy.status(cut,price)).isEqualTo(java.util.List.of("RETROSPECTIVE_ONLY","OUTSIDE_SEGMENT","OUTSIDE_CUT").get(i));
            }
        }
    }
}
