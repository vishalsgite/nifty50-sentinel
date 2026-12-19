package com.zerored.sentinel.financial;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.CorporateAction;
import io.micrometer.core.instrument.MeterRegistry;

final class FinancialPreparedState {
    private final int capacity;
    private final MeterRegistry meters;
    private final LinkedHashMap<Key,Entry> entries=new LinkedHashMap<>(16,.75f,true);

    FinancialPreparedState(int capacity,MeterRegistry meters) {
        if (capacity<0||capacity>256) throw new IllegalArgumentException("Invalid financial prepared-state bound");
        this.capacity=capacity;
        this.meters=meters;
    }

    record Key(FinancialFacts.Context context,UUID listing,LocalDate end,FinancialPeriods.Target target,String source,
               UUID authority,java.time.Instant authorityExpiry,List<CorporateAction> actions,String policy) {
        Key { actions=List.copyOf(actions); }
    }

    record Resolved(FinancialMath.Fundamentals stable,FinancialFacts.Fact shares) {}
    private record Entry(List<FinancialStore.Selection> revisions,List<FinancialFacts.Statement> statements,
                         FinancialMath.Fundamentals stable) {}

    Resolved select(Key key,FinancialFacts.Cut cut,FinancialStore store,boolean reusable) {
        boolean eligible=reusable&&capacity>0;
        var proof=eligible?meters.timer("sentinel.financial.prepared.selection").record(
                () -> store.selectedRevisions(key.context().issuer(),key.source(),key.context(),cut)):List.<FinancialStore.Selection>of();
        boolean cacheable=eligible&&proof!=null&&proof.size()<=512;
        Entry prior=null;
        if (cacheable) {
            synchronized (entries) { prior=entries.get(key); }
        }
        if (prior!=null&&prior.revisions().equals(proof)) {
            meters.counter("sentinel.financial.prepared","outcome","hit").increment();
            var selected=FinancialPeriods.witnessed(prior.statements(),key.context(),cut);
            return new Resolved(prior.stable(),selected.latestShareCount(cut.market()));
        }
        if (prior!=null) meters.counter("sentinel.financial.prepared","outcome","invalidate").increment();
        if (eligible) meters.counter("sentinel.financial.prepared","outcome","miss").increment();
        var statements=store.statements(key.context().issuer(),key.source(),key.context(),cut);
        var qualified=FinancialPeriods.witnessed(statements,key.context(),cut).asOf(cut);
        var built=meters.timer("sentinel.financial.prepared.fundamentals").record(
                () -> FinancialMath.fundamentals(qualified,key.end(),key.target()));
        if (cacheable) {
            // Both reads share the controller's repeatable-read snapshot.
            synchronized (entries) {
                entries.put(key,new Entry(List.copyOf(proof),List.copyOf(statements),built));
                if (entries.size()>capacity) entries.pollFirstEntry();
            }
        }
        return new Resolved(built,qualified.latestShareCount(cut.market()));
    }
}
