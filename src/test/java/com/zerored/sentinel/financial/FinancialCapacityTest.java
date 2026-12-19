package com.zerored.sentinel.financial;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.financial.FinancialFixture.*;
import static org.assertj.core.api.Assertions.*;

class FinancialCapacityTest {
    @Test void diverseFiftyThreeFiscalYears() throws Exception {
        var json=ReferenceFormat.mapper();
        var cut=new Cut(CUT,CUT);
        var fixture=new ArrayList<Context>();
        var prepared=new ArrayList<FinancialMath.Prepared>();
        var build=new ArrayList<Long>();
        var calculations=new ArrayList<Long>();
        var vectors=new ArrayList<Map<String,Object>>();
        var metrics=new java.util.TreeMap<String,Object>();
        var missing=new java.util.TreeMap<String,Long>();
        var eligible=new TreeSet<String>();
        int statements=0,facts=0;
        long eligibleCount=0,scalarCount=0;
        var os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        MemoryMXBean memory=ManagementFactory.getMemoryMXBean();
        long startCpu=os.getProcessCpuTime(),maxHeap=0,gcBefore=gcMillis();
        for(int i=0;i<50;i++) {
            long start=System.nanoTime();
            var c=context(i,Sector.values()[i%Sector.values().length]);
            var documents=corpus(c,i);
            fixture.add(c);
            prepared.add(FinancialMath.prepare(new FinancialPeriods(documents,c),END,FinancialPeriods.Target.QUARTER,cut));
            statements+=documents.size();
            facts+=documents.stream().mapToInt(s->s.facts().size()).sum();
            build.add(System.nanoTime()-start);
        }
        for(int repetition=0;repetition<8;repetition++) {
            long batch=System.nanoTime();
            for(int i=0;i<50;i++) {
                long price=70+i+repetition;
                var result=prepared.get(i).evaluate(price(fixture.get(i),price),
                        Duration.ofSeconds(30),List.of());
                var row=new java.util.TreeMap<String,BigDecimal>();
                var contracts=new java.util.TreeMap<String,Object>();
                for(var metric:result.values()) {
                    String key=metric.definition().key();
                    metrics.putIfAbsent(key,metric.definition());
                    if (repetition==0) contracts.put(key,Map.of("key",key,"version",metric.definition().version(),
                            "unit",metric.definition().unit(),"reason",metric.reason()==null?"NUMERIC":metric.reason().name()));
                    scalarCount++;
                    if(metric.value()!=null) {
                        eligible.add(key);eligibleCount++;
                        row.put(key,metric.value());
                    } else missing.merge(metric.reason().name(),1L,Long::sum);
                }
                if(repetition==0)vectors.add(Map.of("issuer",i,"sector",fixture.get(i).sector(),"price",price,
                        "values",row,"contracts",contracts,"factIds",result.factIds(),
                        "priceRevision",result.price().revision()));
            }
            calculations.add(System.nanoTime()-batch);
            maxHeap=Math.max(maxHeap,memory.getHeapMemoryUsage().getUsed());
        }
        assertThat(statements).isEqualTo(600);
        assertThat(eligibleCount).isGreaterThan(15_000);
        assertThat(vectors).hasSize(50);
        assertThat(missing).containsKeys("INVALID_DENOMINATOR","NOT_APPLICABLE","NO_HISTORICAL_EXPECTATION");
        var path=Path.of("target");
        Files.createDirectories(path);
        Files.write(path.resolve("snt05-vectors.json"),json.writeValueAsBytes(vectors));
        Files.write(path.resolve("snt05-definitions.json"),json.writeValueAsBytes(metrics));
        var evidence=new java.util.LinkedHashMap<String,Object>();
        evidence.put("population",Map.of("issuers",50,"fiscalYears",3,"statements",statements,"facts",facts,"accountingScopes",1,
                "valuationCuts",8,"issuerCalculations",400));
        evidence.put("fixtureAssemblyAndPreparePerIssuerMs",timed(build));
        evidence.put("preparedRepricingPerAll50CutMs",timed(calculations));
        evidence.put("calculationSetsPerSecond",400e9/calculations.stream().mapToLong(Long::longValue).sum());
        evidence.put("cpuMs",((double)(os.getProcessCpuTime()-startCpu))/1_000_000);
        evidence.put("sampledHeapBytes",maxHeap);
        evidence.put("gcMs",gcMillis()-gcBefore);
        evidence.put("scalarCount",scalarCount);
        evidence.put("eligibleCount",eligibleCount);
        evidence.put("unavailableCount",scalarCount-eligibleCount);
        evidence.put("dispositions",missing);
        evidence.put("definitionCount",metrics.size());
        evidence.put("definitionsEligibleInFixture",eligible.size());
        evidence.put("scope","In-memory statement fixture assembly and preparation, then repricing plus result enumeration. No SQL, Kafka, live acquisition or restoration.");
        Files.write(path.resolve("snt05-capacity.json"),json.writeValueAsBytes(evidence));
    }

    static Map<String,Double> timed(List<Long> times) {
        var sorted=times.stream().sorted().toList();
        return Map.of("cold",times.getFirst()/1e6,"p50",percentile(sorted,0.50),"p95",percentile(sorted,0.95),
                "p99",percentile(sorted,0.99),"max",sorted.getLast()/1e6);
    }

    private static double percentile(List<Long> sorted,double p) {return sorted.get((int)Math.ceil(sorted.size()*p)-1)/1e6;}
    private static long gcMillis(){return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(b->Math.max(0,b.getCollectionTime())).sum();}
}
