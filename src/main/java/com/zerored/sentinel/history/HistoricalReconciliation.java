package com.zerored.sentinel.history;

import java.math.BigDecimal;
import java.util.UUID;

import com.zerored.sentinel.market.store.CandleRevisions;

import static com.zerored.sentinel.history.History.*;

final class HistoricalReconciliation {
    private HistoricalReconciliation() {}

    record Comparison(String policy, UUID historicalRevision, Long liveRevision, String disposition,
                      Boolean pricesEqual, Boolean exactVolumeEqual, String historicalAuthority) {}

    static Comparison compare(Revision historical, CandleRevisions.Revision live) {
        if (live == null) return result(historical, null, "NO_LIVE_REVISION", null, null);
        if (historical.basis() != Basis.UNADJUSTED) {
            return result(historical,live,"PRICE_BASIS_UNCOMPARABLE",null,null);
        }
        var candle = live.candle();
        if (!historical.bucketFrom().equals(candle.bucket().from()) || !historical.bucketTo().equals(candle.bucket().to())) {
            return result(historical,live,"SESSION_BOUNDARY_MISMATCH",null,null);
        }
        var values = historical.candle().values();
        boolean equal = agrees(values.open(),candle.openPaise()) && agrees(values.high(),candle.highPaise())
                && agrees(values.low(),candle.lowPaise()) && agrees(values.close(),candle.closePaise());
        Boolean volume = candle.exactVolume() == null ? null : candle.exactVolume() == values.volume();
        String reason = !equal || Boolean.FALSE.equals(volume) ? "RETAIN_BOTH_DISAGREEMENT"
                : candle.incompleteInterval() || !candle.intervalElapsed() || volume == null
                ? "SNAPSHOT_PARTIAL_OR_VOLUME_UNKNOWN" : "COMPARABLE_FIELDS_AGREE";
        return result(historical,live,reason,equal,volume);
    }

    private static Comparison result(Revision historical, CandleRevisions.Revision live, String disposition,
                                     Boolean prices, Boolean volume) {
        return new Comparison("SNT03-COMPARE-1",historical.id(),live == null ? null : live.number(),
                disposition,prices,volume,"EXPLICIT_AS_OF_PROVIDER_REVISION");
    }

    private static boolean agrees(BigDecimal x, int paise) { return x.compareTo(BigDecimal.valueOf(paise, 2)) == 0; }
}
