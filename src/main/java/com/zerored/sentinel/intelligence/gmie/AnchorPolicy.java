package com.zerored.sentinel.intelligence.gmie;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Historical observations remain inspectable even if unsuitable for a snapshot target. */
@Component
public record AnchorPolicy(@Value("${sentinel.basket.short-seconds:5}") int shortSeconds,
                           @Value("${sentinel.basket.long-seconds:15}") int longSeconds) {
    public AnchorPolicy {
        if (shortSeconds<1 || shortSeconds>5 || longSeconds<shortSeconds || longSeconds>15)
            throw new IllegalArgumentException("Invalid SNT-00 snapshot age policy");
    }
    public int seconds(ForecastHorizon horizon) {
        return horizon.minutes()>0 && horizon.minutes()<=5 ? shortSeconds : longSeconds;
    }
    public String status(CompanyIntelligence.Cut cut, CompanyIntelligence.Price price) {
        if (price==null) return "NO_COMPATIBLE_PRICE";
        Instant at=cut.market();
        if (!price.exchangeAt().isBefore(at) || price.lastTradeAt().isAfter(price.exchangeAt())
                || !price.durableAt().isBefore(cut.knowledge())) return "OUTSIDE_CUT";
        if (price.from()==null || at.isAfter(price.to()) || price.lastTradeAt().isBefore(price.from())
                || at.isBefore(price.from().plusSeconds(60))) return "OUTSIDE_SEGMENT";
        if (price.lastTradeAt().isBefore(at.minusSeconds(seconds(cut.horizon())))) return "STALE";
        if (!price.durableAt().isBefore(at)) return "RETROSPECTIVE_ONLY";
        return "ELIGIBLE";
    }
}
