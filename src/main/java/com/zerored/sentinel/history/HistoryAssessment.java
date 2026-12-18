package com.zerored.sentinel.history;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

import static com.zerored.sentinel.history.History.*;

final class HistoryAssessment {
    private HistoryAssessment() {}

    static Assessment assess(Window window, Batch batch, Instant receivedAt) {
        var slots = new HashMap<Instant, Slot>();
        for (Slot slot : window.slots()) slots.put(slot.stamp(), slot);
        var partial = new HashSet<>(window.partialStamps());
        var seen = new HashMap<Instant, Candle>();
        var conflicts = new HashSet<Instant>();
        int malformed = batch.malformed();
        int duplicates = 0;
        int partialRows = 0;
        for (Candle row : batch.candles()) {
            var slot = slots.get(row.sourceTime());
            if (partial.contains(row.sourceTime())) {
                partialRows++;
            } else if (slot == null) {
                malformed++;
            } else if (slot.to().isAfter(receivedAt)) {
                partialRows++;
            } else {
                var first = seen.putIfAbsent(row.sourceTime(), row);
                if (first != null) {
                    if (first.values().numericallyEquals(row.values())) duplicates++;
                    else conflicts.add(row.sourceTime());
                }
            }
        }
        var accepted = new ArrayList<Accepted>();
        var missing = new ArrayList<Instant>();
        for (Slot slot : window.slots()) {
            var row = seen.get(slot.stamp());
            if (row == null) missing.add(slot.stamp());
            else if (!conflicts.contains(slot.stamp())) accepted.add(new Accepted(slot, row));
        }
        Disposition disposition;
        if (!conflicts.isEmpty()) disposition = Disposition.CONFLICTING;
        else if (!missing.isEmpty() || malformed > 0 || partialRows > 0 || !partial.isEmpty()) {
            disposition = batch.candles().isEmpty() && malformed == 0 ? Disposition.EMPTY : Disposition.PARTIAL;
        } else disposition = Disposition.COMPLETE;
        return new Assessment(disposition, List.copyOf(accepted), List.copyOf(missing),
                conflicts.stream().sorted().toList(), duplicates, malformed, partialRows);
    }
}
