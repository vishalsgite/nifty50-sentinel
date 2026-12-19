package com.zerored.sentinel.market.store;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.financial.FinancialFacts;
import com.zerored.sentinel.financial.FinancialStore;
import com.zerored.sentinel.financial.FinancialLoadSeed;
import com.zerored.sentinel.history.History;
import com.zerored.sentinel.history.HistoryLoadSeed;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.context.ConfigurableApplicationContext;

import static com.zerored.sentinel.market.store.MarketQaSupport.now;

final class CapacityAnalytics implements AutoCloseable {
    private final ConfigurableApplicationContext application;
    private final HistoryLoadSeed history;
    private FinancialFacts.Filing original;
    private UUID current;

    private CapacityAnalytics(ConfigurableApplicationContext application,HistoryLoadSeed history) {
        this.application=application;
        this.history=history;
    }

    static CapacityAnalytics open(MarketQaSupport rig,Path files,String mode) throws Exception {
        if ("acquisition".equals(mode)) return new CapacityAnalytics(null,null);
        boolean joint="technical-financial-history".equals(mode);
        boolean financial=joint||"technical-financial".equals(mode);
        var now=now();
        var begin=now.truncatedTo(ChronoUnit.HOURS).minusSeconds(3600);
        var day=LocalDate.ofInstant(now,History.EXCHANGE_ZONE);
        var proof=rig.roster.calendar();
        var past=day.minusDays(1);
        var historicalOpen=past.atTime(9,15).atZone(History.EXCHANGE_ZONE).toInstant();
        var windows=new java.util.ArrayList<>(List.of(new MarketCalendar.Window(Phase.SPECIAL_CONTINUOUS,begin,begin.plusSeconds(10800))));
        if (joint) windows.add(new MarketCalendar.Window(Phase.CONTINUOUS,historicalOpen,historicalOpen.plusSeconds(600)));
        var edition=new MarketCalendar.Edition(1,Scope.SYNTHETIC,proof.id(),proof.version(),proof.zone(),proof.evidence(),
                day.minusDays(1).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),
                day.plusDays(2).atStartOfDay(History.EXCHANGE_ZONE).toInstant(),begin.minusSeconds(1),now.plusSeconds(3600),
                windows);
        var json=ReferenceFormat.mapper();
        var bytes=json.writeValueAsBytes(edition);
        var calendar=Files.write(files.resolve("capacity-calendar.json"),bytes);
        var taxonomy=json.readTree(Files.readAllBytes(files.resolve("snt02-50-cash.json"))).path("slices").get(0).path("taxonomy");
        var read=UUID.randomUUID().toString().replace("-","").repeat(2);
        var write=UUID.randomUUID().toString().replace("-","").repeat(2);
        var props=new HashMap<String,Object>(Map.ofEntries(
                Map.entry("sentinel.technical.enabled",true),Map.entry("sentinel.calculations.technical",true),
                Map.entry("sentinel.technical.read-bearer",read),Map.entry("sentinel.technical.operator-bearer",write),
                Map.entry("sentinel.technical.fixture-expires-at",now.plusSeconds(2400).toString()),
                Map.entry("sentinel.technical.calendar-file",calendar.toString()),
                Map.entry("sentinel.technical.calendar-sha256",MarketNormalizer.digest(bytes)),
                Map.entry("sentinel.financial.enabled",financial),Map.entry("sentinel.calculations.financial",financial),
                Map.entry("sentinel.financial.read-bearer",read),Map.entry("sentinel.financial.operator-bearer",write),
                Map.entry("sentinel.financial.fixture-source","synthetic-capacity"),
                Map.entry("sentinel.financial.fixture-expires-at",now.plusSeconds(2400).toString())));
        taxonomy.path("sectors").forEach(sector -> props.put("sentinel.financial.sectors."+sector.path("id").asString(),"INDUSTRIAL"));
        HistoryLoadSeed historical=joint?new HistoryLoadSeed(past,historicalOpen):null;
        if (historical!=null) props.putAll(Map.of(
                "sentinel.history.enabled",true,"sentinel.history.fixture-endpoint",historical.uri().toString(),
                "sentinel.history.fixture-basis","UNADJUSTED","sentinel.history.calendar-file",calendar.toString(),
                "sentinel.history.calendar-sha256",MarketNormalizer.digest(bytes),
                "sentinel.history.fixture-expires-at",now.plusSeconds(2400).toString(),
                "sentinel.history.read-bearer",read,"sentinel.history.operator-bearer",write));
        ConfigurableApplicationContext context=null;
        try {
            context=MarketQaSupport.start(rig.schema,files,props,app->{});
            var setup=new CapacityAnalytics(context,historical);
            if (financial) {
                var store=context.getBean(FinancialStore.class);
                var fiscal=LocalDate.of(day.getYear()-1,4,1);
                var period=new FinancialFacts.Period(fiscal,fiscal,fiscal.plusMonths(3),1,FinancialFacts.PeriodKind.QUARTER);
                var release=now.minusSeconds(2400);
                int n=0;
                for (var binding:rig.roster.authorized().values()) {
                    var issuer=new FinancialFacts.Context(binding.companyId(),binding.issuerId(),"capacity-"+n,
                            FinancialFacts.Sector.INDUSTRIAL,taxonomy.path("version").asString(),
                            FinancialFacts.Scope.CONSOLIDATED,"fixture-regime","INR","fixture-basis");
                    var filing=new FinancialFacts.Filing(1,"synthetic-capacity","capacity-"+n,1,null,issuer,period,
                            FinancialFacts.Audit.values()[0],release,release,day,List.of(new FinancialFacts.Input(
                                    FinancialFacts.Code.OUTSTANDING_SHARES,BigDecimal.valueOf(1000L+n),FinancialFacts.Unit.SHARES,
                                    0,"capacity-fixture",null,null,release,"RAW_EFFECTIVE_COMMON",false)));
                    var id=FinancialLoadSeed.submit(store,filing,now.plusSeconds(2400));
                    if (n==0) {
                        setup.original=filing;
                        setup.current=id;
                    }
                    n++;
                }
                store.witness();
            }
            return setup;
        } catch (RuntimeException failure) {
            if (context!=null) context.close();
            if (historical!=null) historical.close();
            throw failure;
        }
    }

    void beginConcurrentSources() {
        if (history==null) return;
        var known=now();
        history.begin(application,known);
        var earlier=original;
        var update=new FinancialFacts.Filing(1,earlier.source(),earlier.document(),earlier.version()+1,current,
                earlier.context(),earlier.period(),earlier.audit(),known,known,earlier.publicationDate(),
                List.of(new FinancialFacts.Input(FinancialFacts.Code.OPERATING_REVENUE,BigDecimal.valueOf(200L+earlier.version()),
                        FinancialFacts.Unit.INR,0,"capacity-fixture",null,null,null,null,false)));
        current=FinancialLoadSeed.submit(application.getBean(FinancialStore.class),update,known.plusSeconds(1200));
        original=update;
    }

    Map<String,Double> stateCounters() {
        if (application==null) return Map.of();
        var registry=application.getBean(io.micrometer.core.instrument.MeterRegistry.class);
        var values=new java.util.TreeMap<String,Double>();
        for (String name:List.of("sentinel.technical.checkpoint","sentinel.technical.checkpoint.bars",
                "sentinel.financial.prepared")) {
            for (var meter:registry.find(name).counters()) {
                var id=meter.getId();
                var tag=id.getTag("outcome")==null?id.getTag("mode"):id.getTag("outcome");
                values.put(name+"/"+tag,meter.count());
            }
        }
        return Map.copyOf(values);
    }

    @Override
    public void close() {
        try {
            if (application!=null) application.close();
        } finally {
            if (history!=null) history.close();
        }
    }
}
