package com.zerored.sentinel.financial;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import com.zerored.sentinel.intelligence.FixtureAccess;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("sentinel.financial")
public record FinancialSettings(boolean enabled,String readBearer,String operatorBearer,String fixtureSource,Instant fixtureExpiresAt,
                                @DefaultValue("7d") Duration retention,@DefaultValue("30s") Duration maxPriceAge,
                                @DefaultValue("2") int workers,Map<String,FinancialFacts.Sector> sectors) {
    public FinancialSettings {
        sectors=sectors==null?Map.of():Map.copyOf(sectors);
        if(enabled&&(!FixtureAccess.validBearer(readBearer)||!FixtureAccess.validBearer(operatorBearer)||readBearer.equals(operatorBearer)
                ||!FinancialFacts.label(fixtureSource)||!fixtureSource.startsWith("synthetic-")
                ||!ReferenceFormat.instant(fixtureExpiresAt)||!bounded(retention,Duration.ofDays(31))
                ||!bounded(maxPriceAge,Duration.ofMinutes(5))||workers<1||workers>4||sectors.isEmpty()||sectors.size()>100
                ||sectors.keySet().stream().anyMatch(id->!FinancialFacts.label(id)))) {
            throw new IllegalArgumentException("Invalid financial fixture settings");
        }
    }

    private static boolean bounded(Duration d,Duration maximum) {
        return d!=null&&d.toMillis()>=1&&d.compareTo(maximum)<=0;
    }
}
