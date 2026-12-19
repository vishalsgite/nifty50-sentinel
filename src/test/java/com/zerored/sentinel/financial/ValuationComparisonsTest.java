
package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.financial.ValuationComparisons.*;
import static com.zerored.sentinel.intelligence.Measures.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;

class ValuationComparisonsTest {
    private static final Instant CUT=Instant.parse("2026-12-01T04:00:00Z");
    private static final UUID SUBJECT=new UUID(0,1);
    private static final String BASIS="consolidated-ttm-INR-common";

    @Test void priorMidrankUsesTiesAndRejectsFutureKnowledgeAndExpiredEvidence() {
        var subject=point(SUBJECT,5,CUT,0,"subject",BASIS);
        var rows=List.of(point(SUBJECT,3,CUT.minusSeconds(20),0,"below",BASIS),
                point(SUBJECT,5,CUT.minusSeconds(19),0,"tie1",BASIS),
                point(SUBJECT,5,CUT.minusSeconds(18),0,"tie2",BASIS),
                point(SUBJECT,7,CUT.minusSeconds(17),0,"above",BASIS),
                point(SUBJECT,10,CUT.minusSeconds(16),16,"at-exact-cut",BASIS),
                new Point(SUBJECT,"pe",BASIS,BigDecimal.ONE,CUT.minusSeconds(10),CUT.minusSeconds(9),CUT.plusSeconds(2),"expired"));
        var result=percentile(subject,rows,CUT.plusSeconds(2),4);
        assertThat(result.version()).isEqualTo("valuation-midrank-v1");
        assertThat(result.value()).isEqualByComparingTo("0.5");
        assertThat(result.evidence()).containsExactly("above","below","tie1","tie2");
        assertThat(percentile(subject,rows,CUT.plusSeconds(2),5).reason()).isEqualTo(WARMUP);
        assertThat(percentile(subject,List.of(rows.getFirst(),rows.getFirst()),CUT.plusSeconds(2),1).reason())
                .isEqualTo(INVALID_INPUT);
    }

    @Test void peersRequireSameMarketAndBasisAndExcludeSubjectAndNonpositiveMultiples() {
        var subject=point(SUBJECT,10,CUT,0,"subject",BASIS);
        var peers=List.of(point(new UUID(0,2),8,CUT,0,"middle",BASIS),
                point(new UUID(0,3),12,CUT,0,"above",BASIS),
                point(new UUID(0,4),2,CUT,0,"below",BASIS),
                point(new UUID(0,5),0,CUT,0,"zero",BASIS),
                point(new UUID(0,6),3,CUT,0,"standalone","standalone"),
                point(new UUID(0,7),2,CUT.minusSeconds(1),0,"different-cut",BASIS),subject);
        var result=relativeToPeers(subject,peers,CUT.plusSeconds(2),3);
        assertThat(result.version()).isEqualTo("valuation-peer-median-v1");
        assertThat(result.value()).isEqualByComparingTo("1.25");
        assertThat(result.evidence()).containsExactly("above","below","middle");
        assertThat(relativeToPeers(subject,peers,CUT.plusSeconds(2),4).reason()).isEqualTo(NO_PEERS);
        assertThat(relativeToPeers(subject,peers,CUT,3).reason()).isEqualTo(UNQUALIFIED_SOURCE);
    }

    private static Point point(UUID issuer,int value,Instant market,int knowledgeLag,String id,String basis) {
        return new Point(issuer,"pe",basis,BigDecimal.valueOf(value),market,market.plusSeconds(knowledgeLag),
                CUT.plusSeconds(60),id);
    }
}
