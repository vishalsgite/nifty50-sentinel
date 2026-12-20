package com.zerored.sentinel.forecast;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.intelligence.gmie.ForecastHorizon;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OperationalProjectionTest {
    private static final Instant DECISION=Instant.parse("2026-01-01T04:00:00Z");
    private static final UUID ID=new UUID(9,1);

    private OperationalProjection.Vector source(String profile,Instant end) {
        return new OperationalProjection.Vector(OperationalProjection.VERSION,"OBSERVED_CONTEXT_ONLY","UNPROVED",false,
                ID,null,ID,profile,DECISION.minusSeconds(60),DECISION,DECISION.plusSeconds(2),DECISION.plusSeconds(4),
                DECISION.plusSeconds(5),ID,"reference","calendar","taxonomy","v1","basket","CLOSING_MINUTE","D","PARTIAL",null,
                DECISION.minusSeconds(120),end,null,null,Map.of(),Map.of(),null,List.of(),List.of(),Map.of());
    }

    @Test void sameSegmentAllowsExactEndWithoutShorteningOrUsingOutcome() {
        var rows=OperationalProjection.obligations(source("MARKET_ONLY",DECISION.plusSeconds(300)),
                Arrays.asList(ForecastHorizon.values()),DECISION.plusSeconds(5));
        assertEquals(9,rows.size());
        var m5=rows.stream().filter(v -> v.horizon()==ForecastHorizon.M5).findFirst().orElseThrow();
        var m10=rows.stream().filter(v -> v.horizon()==ForecastHorizon.M10).findFirst().orElseThrow();
        assertEquals(DECISION.plusSeconds(300),m5.target());
        assertEquals("NOT_KNOWN_BY_DECISION",m5.timing());
        assertEquals("SOURCE_MISSING",m5.authority());
        assertEquals(DECISION.plusSeconds(600),m10.target());
        assertEquals("OUTSIDE_SEGMENT",m10.timing());
        assertEquals(m5.target(),rows.getLast().target());
    }

    @Test void retainedContextNeverBecomesAForecastAndLateTargetsStayExplicit() {
        assertTrue(OperationalProjection.obligations(source("GMIE_SYNTHETIC",DECISION.plusSeconds(3600)),
                List.of(ForecastHorizon.M1),DECISION.plusSeconds(2)).isEmpty());
        var late=OperationalProjection.obligations(source("MARKET_ONLY",DECISION.plusSeconds(3600)),
                List.of(ForecastHorizon.M1),DECISION.plusSeconds(60));
        assertEquals("LATE_FOR_TARGET",late.getFirst().timing());
        var missing=OperationalProjection.obligations(source("MARKET_ONLY",null),List.of(ForecastHorizon.REMAINING_SESSION),
                DECISION.plusSeconds(2));
        assertNull(missing.getFirst().target());
        assertEquals("UNQUALIFIED_SEGMENT",missing.getFirst().timing());
    }
}
