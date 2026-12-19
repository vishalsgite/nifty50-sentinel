package com.zerored.sentinel.technical;

import java.time.Instant;
import java.time.LocalDate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.zerored.sentinel.technical.TechnicalInputs.*;
import static org.assertj.core.api.Assertions.assertThat;

class TechnicalCapacityTest {
    @ParameterizedTest
    @EnumSource(Interval.class)
    void all50ComparableSessionsAndSynchronizedCompletedCuts(Interval interval) throws Exception {
        int sessionMinutes = 375;
        long barSeconds = interval.daily() ? sessionMinutes * 60L : interval.duration().toSeconds();
        int slots = (int) (sessionMinutes * 60L / barSeconds);
        int priorSessions = interval.daily() ? 259 : 20;
        var engine=new TechnicalEngine(Windows.defaults());
        var states=new ArrayList<TechnicalEngine.State>();
        var series=new ArrayList<Series>();
        for(int i=0;i<50;i++) {
            UUID id=new UUID(0,100+i);
            var subject=new Series(id,id,id,interval,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"fixture","cal");
            series.add(subject);
            states.add(engine.start(subject));
        }
        long start=System.nanoTime(),updates=0,attempted=0,eligible=0;
        var timings=new ArrayList<Long>();
        var memory=java.lang.management.ManagementFactory.getMemoryMXBean();
        long sampledHeap=0;
        long cpu=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
        for(int d=0;d<=priorSessions;d++) {
            for(int slot=0;slot<slots;slot++) {
                Instant open=TechnicalContractTest.START.plusSeconds(86_400L*d+barSeconds*slot);
                var cut=new Cut(open.plusSeconds(barSeconds),open.plusSeconds(barSeconds+2));
                long cutStart=System.nanoTime();
                for(int i=0;i<50;i++) {
                    double price=110+i+(d%7)+slot/100.0;
                    long volume=d<priorSessions?100+d%20:150;
                    var b=new Bar("b"+d+"-"+slot,series.get(i),TechnicalContractTest.EDITION,open,open.plusSeconds(barSeconds),
                            open.plusSeconds(barSeconds+1),d*(long)slots+slot,LocalDate.of(2026,1,1).plusDays(d),d,
                            "cash-375",slot,slots,price,price+1,price-1,price,volume,true);
                    states.get(i).accept(b);
                    updates++;
                    if(d==priorSessions) {
                        var output=states.get(i).result(cut,1_000_000.0);
                        attempted+=output.size();
                        eligible+=output.stream().filter(x->x.value()!=null).count();
                        if (slot == slots-1) {
                            var values = TechnicalContractTest.map(output);
                            assertThat(values.get("rvol/20").value().doubleValue())
                                    .isCloseTo(150/109.5,org.assertj.core.api.Assertions.within(1e-12));
                            if (interval.daily()) {
                                assertThat(values.get("sma/60").value()).isPositive();
                                assertThat(values.get("yang_zhang_variance/20").value()).isPositive();
                            }
                        }
                    }
                }
                if(d==priorSessions)timings.add(System.nanoTime()-cutStart);
            }
            sampledHeap=Math.max(sampledHeap,memory.getHeapMemoryUsage().getUsed());
        }
        long elapsed=System.nanoTime()-start;
        long usedCpu=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpu;
        assertThat(updates).isEqualTo((priorSessions+1L)*slots*50);
        assertThat(timings).hasSize(slots);
        assertThat(attempted).isGreaterThan(slots*50L);
        var measures=new java.util.LinkedHashMap<String,Object>();
        measures.put("interval",interval.name());
        measures.put("listings",50); measures.put("priorSessions",priorSessions); measures.put("slotsPerSession",slots);
        measures.put("updatedBars",updates); measures.put("synchronizedTargetCuts",slots);
        measures.put("targetListingCutSets",slots*50); measures.put("attempted",attempted);
        measures.put("eligible",eligible); measures.put("unavailable",attempted-eligible);
        measures.put("all50UpdateAndCalculateP50Ms",percentile(timings,.50));
        measures.put("all50UpdateAndCalculateP95Ms",percentile(timings,.95));
        measures.put("all50UpdateAndCalculateP99Ms",percentile(timings,.99));
        measures.put("all50UpdateAndCalculateMaxMs",percentile(timings,1));
        measures.put("elapsedMs",elapsed/1e6); measures.put("cpuMs",usedCpu/1e6); measures.put("sampledHeapBytes",sampledHeap);
        var gc=java.lang.management.ManagementFactory.getGarbageCollectorMXBeans();
        measures.put("processCumulativeGcMs",gc.stream().filter(bean->bean.getCollectionTime()>=0)
                .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum());
        String suffix = interval == Interval.MINUTE ? "" : "-" + interval.name().toLowerCase(java.util.Locale.ROOT);
        Files.writeString(Path.of("target/snt04-capacity" + suffix + ".json"),
                ReferenceFormat.mapper().writeValueAsString(measures));
    }

    private static double percentile(List<Long> values,double p) {
        var sorted=values.stream().sorted().toList();
        return sorted.get((int)Math.ceil(sorted.size()*p)-1)/1e6;
    }
}
