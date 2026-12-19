package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import static java.math.BigDecimal.*;
import static org.assertj.core.api.Assertions.assertThat;

class BasketOracleTest {
    @Test void exportAllFiftyForIndependentDecimalScoring() throws Exception {
        var rows=new ArrayList<BasketMath.Input>();
        var exposures=new TreeMap<UUID,Double>();
        var membership=new TreeMap<UUID,String>();
        var policy=new BasketMath.Policy(50,5,ZERO);
        for (int i=1;i<=50;i++) {
            var key=new UUID(0,i);
            int start=10000+7*i;
            int end=start+i*17%23-11;
            String sector="S"+i%5;
            rows.add(new BasketMath.Input(key,sector,valueOf(start,2),valueOf(end,2),valueOf(i*400L),
                    new BigDecimal(".5"),new BigDecimal(".75"),null,null,BasketMath.Crossing.NONE,null,null,null));
            exposures.put(key,i*150.0*start/100/97);
            membership.put(key,sector);
        }
        var actual=BasketMath.evaluate(policy,BasketMath.Tier.A,rows,valueOf(97),valueOf(200000),valueOf(200003));
        var samples=new ArrayList<Dependence.Sample>();
        for (int t=1;t<=64;t++) {
            var returns=new TreeMap<UUID,Double>();
            for (int i=1;i<=50;i++) returns.put(new UUID(0,i),((i*t+7*t*t)%113-56)/10000.0);
            samples.add(new Dependence.Sample(Instant.EPOCH.plusSeconds(60L*t),"cash",returns,(t%7-3)/1000.0));
        }
        var matrix=Dependence.calculate(samples,exposures,membership,60,20,Duration.ofMinutes(1),"cash");
        assertThat(matrix.psd()).isTrue();
        assertThat(matrix.samples()).isEqualTo(60);
        Files.writeString(Path.of("target/basket-oracle-input.json"),ReferenceFormat.mapper().writeValueAsString(
                Map.of("state",actual,"dependence",matrix)));
    }
}
