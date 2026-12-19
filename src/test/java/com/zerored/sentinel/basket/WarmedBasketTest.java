package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.market.*;
import com.zerored.sentinel.reference.*;
import com.zerored.sentinel.technical.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.*;
import static com.zerored.sentinel.reference.ReferenceData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real indicator arithmetic and calendar, deterministic substitutes for the external read boundaries. */
class WarmedBasketTest {
    private static final Instant OPEN=Instant.parse("2026-12-15T03:45:00Z");
    private static final Instant END=OPEN.plusSeconds(3600);
    private static final Instant KNOWN=END.plusSeconds(2);
    private static final UUID EDITION=new UUID(1,1);
    private static final Cut CUT=new Cut(Profile.MARKET_ONLY,END,KNOWN,ForecastHorizon.M5);

    @Test void completeWarmedPopulationIncludesGridParticipationAndRejectsIncompatibleSegments(@TempDir Path files) throws Exception {
        var json=ReferenceFormat.mapper();
        var artifact=json.readValue(Files.readAllBytes(Path.of("fixtures/reference/synthetic-50-v1.json")),Artifact.class);
        var slice=artifact.slices().getFirst();
        var cal=slice.calendar();
        var bytes=json.writeValueAsBytes(new MarketCalendar.Edition(1,Scope.SYNTHETIC,cal.id(),cal.version(),cal.zone(),
                cal.evidence(),OPEN,END,OPEN.minusSeconds(1),END.plusSeconds(600),
                List.of(new MarketCalendar.Window(MarketData.Phase.CONTINUOUS,OPEN,END))));
        var settings=mock(TechnicalSettings.class);
        when(settings.calendarFile()).thenReturn(Files.write(files.resolve("calendar.json"),bytes));
        when(settings.calendarSha256()).thenReturn(MarketNormalizer.digest(bytes));
        when(settings.fixtureExpiresAt()).thenReturn(END.plusSeconds(600));
        when(settings.averages()).thenReturn(List.of(5,20,60));
        when(settings.momentum()).thenReturn(List.of(5,20));
        var service=mock(SentinelSettings.class,RETURNS_DEEP_STUBS);
        when(service.reference().expectedMembers()).thenReturn(50);
        var source=mock(CompanyIntelligence.class);
        var reference=mock(ReferenceQueryService.class);
        var index=mock(TechnicalController.class);
        var refCut=new ReferenceQuery.Cut(Scope.SYNTHETIC,END,KNOWN);
        when(reference.cut(Scope.SYNTHETIC,END,KNOWN)).thenReturn(refCut);
        var provenance=mock(ReferenceQuery.Provenance.class);
        when(provenance.editionId()).thenReturn(EDITION);
        when(provenance.knownAt()).thenReturn(OPEN.minusSeconds(10));
        var weights=new ReferenceQuery.WeightStatus(ReferenceQuery.Status.AVAILABLE,null,slice.weights(),null);
        var members=new ReferenceQuery.Membership(OPEN,END.plusSeconds(60),50,50,null,cal,slice.taxonomy(),weights);
        when(reference.universe(refCut)).thenReturn(new ReferenceQuery.Response<>(1,"NIFTY_50",refCut,
                ReferenceQuery.Status.AVAILABLE,null,ReferenceQuery.Qualification.SYNTHETIC_FIXTURE,provenance,members,slice.members()));
        when(reference.actions(eq(refCut),any())).thenReturn(new ReferenceQuery.Response<>(1,"NIFTY_50",refCut,
                ReferenceQuery.Status.AVAILABLE,null,ReferenceQuery.Qualification.SYNTHETIC_FIXTURE,provenance,members,List.of()));
        var rows=new ArrayList<Company>();
        var prices=new HashMap<UUID,Integer>();
        for (var m:slice.members()) {
            int i=rows.size();
            prices.put(m.primaryListing().id(),i);
            var features=new HashMap<String,Feature>();
            for (var frame:List.of(Interval.MINUTE,Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES))
                features.put(frame.name(),warmed(m,i,frame));
            rows.add(new Company(m.companyId(),m.issuerId(),m.securityId(),m.isin(),m.primaryListing().id(),m.sectorId(),
                    m.position().fraction(),"QUALIFIED",price(i,END),"QUALIFIED",features,"WITHHELD",List.of(),
                    null,null,"ELIGIBLE",Map.of()));
        }
        when(source.price(any(),any(),any())).thenAnswer(call->{
            Member m=call.getArgument(0);
            Cut cut=call.getArgument(2);
            return price(prices.get(m.primaryListing().id()),cut.market());
        });
        when(index.indexAnchor(any(),eq(KNOWN),eq(5))).thenAnswer(call->{
            Instant at=call.getArgument(0);
            return new TechnicalController.IndexAnchor("synthetic-index",EDITION,"NIFTY_50",settings.calendarSha256(),
                    new UUID(2,at.getEpochSecond()),at.minusSeconds(2),at.minusSeconds(1),END.plusSeconds(300),
                    BigDecimal.valueOf(3000+Duration.between(OPEN,at).toMinutes()));
        });
        var snapshot=new Snapshot(ForecastHorizon.VERSION,CUT,EDITION,slice.taxonomy().id(),slice.taxonomy().version(),
                END.plusSeconds(300),new Coverage(50,Map.of(),3,Map.of(),50,null,null,false,
                Map.of("financial",new Population(32,null),"direct",new Population(8,null),
                        "sector",new Population(15,null),"crossPlanCoherent",new Population(0,null),
                        "membership",new Population(50,BigDecimal.ONE)),5),rows,List.of(),List.of());
        var revision=new CompanySnapshots.Revision(EDITION,null,KNOWN.plusSeconds(1),snapshot);
        var assembler=new BasketAssembly(source,new AnchorPolicy(5,15),index,settings,reference,service,5,BigDecimal.ZERO,20,20);
        var request=new BasketState.Request(BasketState.Mode.MARKET_ONLY,EDITION,END.minusSeconds(60),null);
        var result=assembler.assemble(request,revision,KNOWN.plusSeconds(2));
        try (var checks=new org.assertj.core.api.AutoCloseableSoftAssertions()) {
            checks.assertThat(result.coverage()).doesNotContainKeys("financial","direct","sector","crossPlanCoherent");
            for (int minutes:List.of(5,15)) {
                var earlier=new BasketState.Request(BasketState.Mode.MARKET_ONLY,EDITION,END.minusSeconds(minutes*60L),null);
                var longer=assembler.assemble(earlier,revision,KNOWN.plusSeconds(2));
                checks.assertThat(json.valueToTree(longer).path("volumeWindow").asString("UNSPECIFIED"))
                        .isEqualTo("CLOSING_MINUTE");
                checks.assertThat(longer.attribution().basket().volume()).isEqualByComparingTo("10000");
            }
        }
        assertThat(result.endSkewMillis()).isEqualTo(3000);
        assertThat(result.trends()).hasSize(5);
        assertThat(result.trends().values()).allMatch(p->p.positive()==50&&p.available()==50);
        assertThat(result.attribution().basket().volume()).isEqualByComparingTo("10000");
        assertThat(result.attribution().basket().aboveNormalVolume()).isEqualTo(50);
        assertThat(result.attribution().basket().points()).isEqualByComparingTo("0.25");
        assertThat(result.dependence().samples()).isEqualTo(20);
        assertThat(result.dependence().psd()).isTrue();
        assertThatThrownBy(()->assembler.assemble(new BasketState.Request(BasketState.Mode.MARKET_ONLY,EDITION,
                OPEN.minusSeconds(60),null),revision,KNOWN.plusSeconds(2))).hasMessage("MEMBERSHIP_CHANGE_OR_UNQUALIFIED");
        assertThatThrownBy(()->assembler.assemble(new BasketState.Request(BasketState.Mode.MARKET_ONLY,EDITION,
                OPEN,null),revision,KNOWN.plusSeconds(2))).hasMessage("NO_COMMON_SEGMENT");
    }

    private static Price price(int i,Instant at) {
        var time=at.minusSeconds(1+i%4);
        return new Price(new UUID(10+i,at.getEpochSecond()),10000+i+(int)Duration.between(OPEN,at).toMinutes(),
                time,time,at.minusMillis(500),"fixture",END.plusSeconds(300),OPEN,END);
    }

    private static Feature warmed(Member m,int i,Interval grid) {
        var series=new TechnicalInputs.Series(m.companyId(),m.securityId(),m.primaryListing().id(),grid,
                TechnicalInputs.Source.SYNTHETIC_FIXTURE,TechnicalInputs.Basis.CASH_RAW,"fixture-cash","fixture-calendar");
        int step=(int)grid.duration().toMinutes();
        var bars=new ArrayList<TechnicalInputs.Bar>();
        for (int d=0;d<=20;d++) for (int k=0;k<60/step;k++) {
            var from=OPEN.minus(Duration.ofDays(20-d)).plusSeconds(60L*step*k);
            var to=from.plus(grid.duration());
            double open=(10000+i+k*step)/100.0;
            double close=(10000+i+(k+1)*step)/100.0;
            bars.add(new TechnicalInputs.Bar("bar-"+bars.size(),series,EDITION,from,to,to.plusMillis(500),bars.size(),
                    LocalDate.ofInstant(from,ZoneOffset.UTC),d,"regular",k,60/step,open,close,open,close,
                    (d==20?200L:100L)*step,true,60));
        }
        var values=new TechnicalEngine(TechnicalInputs.Windows.defaults()).batch(series,bars,
                new TechnicalInputs.Cut(END,END.plusSeconds(1)),null);
        var data=new HashMap<String,BigDecimal>();
        for (var metric:values) if (metric.value()!=null) {
            String key=metric.definition().key();
            data.put(key,metric.value());
            if (metric.window()!=null) data.put(key+"/"+metric.window(),metric.value());
        }
        assertThat(data.get("rvol")).isEqualByComparingTo("2");
        assertThat(data.get("interval_rvol")).isEqualByComparingTo("2");
        return new Feature(new UUID(100+i,step),END,END.plusSeconds(1),END.plusMillis(1500),data.size(),Map.of(),data);
    }
}
