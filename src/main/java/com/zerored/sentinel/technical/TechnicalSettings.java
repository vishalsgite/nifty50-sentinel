package com.zerored.sentinel.technical;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.zerored.sentinel.intelligence.FixtureAccess;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("sentinel.technical")
public record TechnicalSettings(boolean enabled,String readBearer,String operatorBearer,Path calendarFile,String calendarSha256,
                                Instant fixtureExpiresAt,@DefaultValue("12000") int maximumBars,
                                @DefaultValue("5s") Duration bookMaxAge,@DefaultValue("7d") Duration retention,
                                @DefaultValue({"5","20","60"}) List<Integer> averages,
                                @DefaultValue({"5","20","60"}) List<Integer> momentum,
                                @DefaultValue("14") int rsi,@DefaultValue("14") int atr,@DefaultValue("14") int adx,
                                @DefaultValue("12") int fast,@DefaultValue("26") int slow,@DefaultValue("9") int signal,
                                @DefaultValue("20") int bands,@DefaultValue("20") int volatility,@DefaultValue("20") int trailing,
                                @DefaultValue("15") int opening,@DefaultValue("20") int volumeSessions,
                                @DefaultValue("20") int yangZhang,@DefaultValue("20") int minPairs,
                                @DefaultValue("1e-14") double benchmarkVarianceFloor,
                                @DefaultValue({"5","10","20","30","60"}) List<Integer> dailyVolatility,Annualization annualization) {
    public TechnicalSettings {
        if (enabled&&(!FixtureAccess.validBearer(readBearer)||!FixtureAccess.validBearer(operatorBearer)||readBearer.equals(operatorBearer)
                ||calendarFile==null||!ReferenceFormat.matches(calendarSha256,ReferenceFormat.HEX_SHA)
                ||!ReferenceFormat.instant(fixtureExpiresAt)||maximumBars<1||maximumBars>12_000||bookMaxAge.isNegative()
                ||bookMaxAge.isZero()||bookMaxAge.compareTo(Duration.ofMinutes(1))>0||retention.isZero()||retention.isNegative()
                ||retention.compareTo(Duration.ofDays(31))>0)) throw new IllegalArgumentException("Invalid technical fixture settings");
        new TechnicalInputs.Windows(averages,momentum,rsi,atr,adx,fast,slow,signal,bands,volatility,trailing,opening,
                volumeSessions,yangZhang,minPairs,benchmarkVarianceFloor,dailyVolatility);
    }

    TechnicalInputs.Windows windows() {
        return new TechnicalInputs.Windows(averages,momentum,rsi,atr,adx,fast,slow,signal,bands,volatility,trailing,opening,
                volumeSessions,yangZhang,minPairs,benchmarkVarianceFloor,dailyVolatility);
    }
}
