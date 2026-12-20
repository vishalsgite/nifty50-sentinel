package com.zerored.sentinel.forecast;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class OperationalPriceHistoryTest {
    private static final Instant CUT=Instant.parse("2028-01-01T04:17:00Z");
    private static final List<BigDecimal> LEVELS=List.of("100","110","110","99","90","100").stream()
            .map(BigDecimal::new).toList();

    @Test void exactGridAndNewestFirstWeightedHistory() {
        var grid=OperationalPriceHistory.grid(CUT);
        assertThat(grid.getFirst()).isEqualTo(Instant.parse("2028-01-01T04:11:58Z"));
        assertThat(grid.getLast()).isEqualTo(Instant.parse("2028-01-01T04:16:58Z"));
        var result=OperationalPriceHistory.signal(samples(grid));
        assertThat(result.newestFirstReturns()).hasSize(5);
        double[] expected={1.0/9,-1.0/11,-.1,0,.1};
        for (int i=0;i<5;i++) assertThat(result.newestFirstReturns().get(i)).isCloseTo(expected[i],offset(1e-15));
        double independent=.4*expected[0]+.24*expected[1]+.144*expected[2]+.0864*expected[3]+.1296*expected[4];
        assertThat(result.ew()).isCloseTo(independent,offset(1e-15));
    }

    @Test void mixedAuthorityBrokenGridAndMissingObservationCannotProduceSignal() {
        var grid=OperationalPriceHistory.grid(CUT);
        var inputs=samples(grid);
        assertThat(OperationalPriceHistory.signal(inputs.subList(0,5))).isNull();
        inputs.set(2,sample(grid.get(2),LEVELS.get(2),"other-rights"));
        assertThat(OperationalPriceHistory.signal(inputs)).isNull();
        inputs.set(2,sample(grid.get(2).minusSeconds(1),LEVELS.get(2),"fixture-rights"));
        assertThat(OperationalPriceHistory.signal(inputs)).isNull();
        inputs.set(2,sample(grid.get(2),null,"fixture-rights"));
        assertThat(OperationalPriceHistory.signal(inputs)).isNull();
    }

    private static ArrayList<OperationalPriceHistory.Sample> samples(List<Instant> grid) {
        var inputs=new ArrayList<OperationalPriceHistory.Sample>();
        for (int i=0;i<grid.size();i++) inputs.add(sample(grid.get(i),LEVELS.get(i),"fixture-rights"));
        return inputs;
    }

    private static OperationalPriceHistory.Sample sample(Instant at,BigDecimal level,String authority) {
        return new OperationalPriceHistory.Sample("QUALIFIED",at,UUID.randomUUID(),level,at.plusSeconds(1),authority,
                CUT.plusSeconds(60));
    }
}
