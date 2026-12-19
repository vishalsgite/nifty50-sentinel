package com.zerored.sentinel.technical;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.intelligence.Measures.Result;
import com.zerored.sentinel.market.MarketData.*;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.technical.TechnicalInputs.*;
import static org.assertj.core.api.Assertions.*;

class TechnicalContractTest {
    static final UUID EDITION=UUID.nameUUIDFromBytes("technical-fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    static final Instant START=Instant.parse("2026-01-01T03:45:00Z");
    static final Series DAILY=new Series(EDITION,EDITION,EDITION,Interval.DAILY,Source.SYNTHETIC_FIXTURE,
            Basis.CASH_RAW,"fixture-basis","calendar-fixture");

    @Test void decimalOracleAndStreamingReplayAgree() throws Exception {
        var process=new ProcessBuilder(System.getProperty("sentinel.python","python"),"scripts/snt04_oracle.py")
                .redirectErrorStream(true).start();
        assertThat(process.waitFor()).withFailMessage("%s",new String(process.getInputStream().readAllBytes())).isZero();
        var cases=ReferenceFormat.mapper().readTree(Files.readAllBytes(Path.of("target/snt04-decimal.json")));
        int compared=0,withheld=0;
        double maxAbs=0,maxRelative=0;
        var engine=new TechnicalEngine(Windows.defaults(),new Annualization("fixture-oracle-249",249,375));
        for(var trial:cases) {
            var rows=new ArrayList<Bar>();
            for(var values:trial.path("bars")) {
                int i=rows.size();
                rows.add(daily(i,decimal(values.get(0)),decimal(values.get(1)),decimal(values.get(2)),decimal(values.get(3)),375));
            }
            var last=rows.getLast();
            var cut=new Cut(last.to(),last.available().plusSeconds(1));
            var stream=engine.start(DAILY);
            for(var row:rows)stream.accept(row);
            assertThat(stream.result(cut,null)).isEqualTo(engine.batch(DAILY,rows,cut,null));
            var actual=map(stream.result(cut,null));
            for(var entry:trial.path("expected").properties()) {
                var result=actual.get(entry.getKey());
                assertThat(result).describedAs(entry.getKey()).isNotNull();
                if(entry.getValue().isNull()) {assertThat(result.value()).describedAs(entry.getKey()).isNull();withheld++;continue;}
                if (entry.getKey().startsWith("sample_return_variance/")||entry.getKey().startsWith("population_return_variance/")) {
                    assertThat(result.definition().unit()).isEqualTo("log-return^2/sampling-period");
                }
                assertThat(result.reason()).isNull();
                double gold=decimal(entry.getValue());
                assertThat(result.value()).describedAs(entry.getKey()).isNotNull();
                double got=result.value().doubleValue(), error=Math.abs(got-gold);
                assertThat(error).describedAs("%s %s %s",trial.path("case").asString(),entry.getKey(),rows.size())
                        .isLessThanOrEqualTo(Math.max(result.definition().unit().startsWith("INR")?1e-8:1e-10,Math.abs(gold)*1e-9));
                maxAbs=Math.max(maxAbs,error);
                if(Math.abs(gold)>1e-8)maxRelative=Math.max(maxRelative,error/Math.abs(gold));
                compared++;
            }
        }
        var intraday=ReferenceFormat.mapper().readTree(Files.readAllBytes(Path.of("target/snt04-intraday-decimal.json")));
        int intradayComparisons=0;
        double intradayMaxError=0;
        for (var trial:intraday) {
            int minutes=trial.path("minutes").asInt();
            var interval=switch(minutes) {
                case 1 -> Interval.MINUTE;
                case 5 -> Interval.FIVE_MINUTES;
                case 15 -> Interval.FIFTEEN_MINUTES;
                default -> throw new AssertionError("Unexpected fixture interval");
            };
            var series=new Series(EDITION,EDITION,EDITION,interval,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"fixture-basis","calendar-fixture");
            var bars=new ArrayList<Bar>();
            for (var values:trial.path("bars")) {
                int slot=bars.size();
                var from=START.plusSeconds(slot*60L*minutes);
                var to=from.plusSeconds(60L*minutes);
                bars.add(new Bar("intraday-"+slot,series,EDITION,from,to,to.plusSeconds(1),slot,LocalDate.of(2026,1,1),
                        1,"fixture-375",slot,375/minutes,decimal(values.get(0)),decimal(values.get(1)),decimal(values.get(2)),
                        decimal(values.get(3)),100L+slot%13,true,375));
            }
            var head=bars.getLast();
            var cut=new Cut(head.to(),head.available().plusSeconds(1));
            var complete=engine.batch(series,bars,cut,1_000_000.0);
            var incremental=engine.start(series);
            bars.forEach(incremental::accept);
            assertThat(incremental.result(cut,1_000_000.0)).isEqualTo(complete);
            var values=map(complete);
            var withoutOpening=map(engine.batch(series,bars.subList(1,bars.size()),cut,null));
            assertThat(withoutOpening.get("session_realized_variance/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
            assertThat(withoutOpening.get("annual_session_realized_volatility/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
            var specialEngine=new TechnicalEngine(Windows.defaults(),new Annualization("fixture-oracle-249",249,360));
            assertThat(map(specialEngine.batch(series,bars,cut,null)).get("annual_session_realized_volatility/").reason())
                    .isEqualTo(Reason.INCOMPATIBLE_BASIS);
            var beforeFinalWitness=map(engine.batch(series,bars,new Cut(head.to(),head.available()),null));
            assertThat(beforeFinalWitness.get("session_realized_volatility/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
            for (var entry:trial.path("expected").properties()) {
                var result=values.get(entry.getKey());
                assertThat(result).as(entry.getKey()).isNotNull();
                if (entry.getValue().isNull()) {
                    assertThat(result.reason()).isEqualTo(Reason.INVALID_DENOMINATOR);
                } else {
                    assertThat(result.reason()).isNull();
                    var expected=decimal(entry.getValue());
                    assertThat(result.value()).as(entry.getKey()).isNotNull();
                    double error=Math.abs(result.value().doubleValue()-expected);
                    assertThat(error).as("%s %s %s",interval,trial.path("case").asString(),entry.getKey())
                            .isLessThanOrEqualTo(Math.max(1e-10,Math.abs(expected)*1e-9));
                    intradayMaxError=Math.max(intradayMaxError,error);
                }
                intradayComparisons++;
            }
        }
        Files.writeString(Path.of("target/snt04-intraday-oracle-summary.json"),ReferenceFormat.mapper().writeValueAsString(
                java.util.Map.of("windows",intraday.size(),"comparisons",intradayComparisons,"maxAbsolute",intradayMaxError)));
        verifySynchronizedRatios();
        Files.writeString(Path.of("target/snt04-oracle-summary.json"),ReferenceFormat.mapper().writeValueAsString(
                java.util.Map.of("windows",cases.size(),"comparisons",compared,"withheld",withheld,"maxAbsolute",maxAbs,
                        "maxRelativeOutsideNearZero",maxRelative)));
    }

    private static void verifySynchronizedRatios() throws Exception {
        var end=START.plusSeconds(1800);
        var cut=new Cut(end,end.plusSeconds(2));
        var minute=grid(Interval.MINUTE,false);
        var five=grid(Interval.FIVE_MINUTES,false);
        var fifteen=grid(Interval.FIFTEEN_MINUTES,false);
        var expected=ReferenceFormat.mapper().readTree(Files.readAllBytes(Path.of("target/snt04-ratio-decimal.json")));
        var values=map(SessionVarianceRatios.calculate(minute,five,fifteen,START,end,cut));
        double maxError=0;
        for(var entry:expected.properties()) {
            var key="session_variance_ratio_"+entry.getKey()+"/";
            assertThat(values).containsKey(key);
            var measure=values.get(key);
            assertThat(measure.definition().version()).isEqualTo("SNT04-C1");
            assertThat(measure.definition().unit()).isEqualTo("fraction");
            assertThat(measure.reason()).isNull();
            double error=Math.abs(measure.value().doubleValue()-decimal(entry.getValue()));
            assertThat(error).isLessThanOrEqualTo(1e-10);
            maxError=Math.max(maxError,error);
        }
        var missing=map(SessionVarianceRatios.calculate(minute.subList(1,minute.size()),five,fifteen,START,end,cut));
        assertThat(missing.get("session_variance_ratio_1m_5m/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
        var incompatible=map(SessionVarianceRatios.calculate(minute,grid(Interval.FIVE_MINUTES,true),fifteen,START,end,cut));
        assertThat(incompatible.get("session_variance_ratio_1m_5m/").reason()).isEqualTo(Reason.INCOMPATIBLE_BASIS);
        var flat=map(SessionVarianceRatios.calculate(grid(Interval.MINUTE,true),grid(Interval.FIVE_MINUTES,true),
                grid(Interval.FIFTEEN_MINUTES,true),START,end,cut));
        assertThat(flat.get("session_variance_ratio_1m_5m/").reason()).isEqualTo(Reason.INVALID_DENOMINATOR);
        var exact=map(SessionVarianceRatios.calculate(minute,five,fifteen,START,end,new Cut(end,end.plusSeconds(1))));
        assertThat(exact.get("session_variance_ratio_1m_15m/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
        Files.writeString(Path.of("target/snt04-ratio-oracle-summary.json"),ReferenceFormat.mapper().writeValueAsString(
                java.util.Map.of("alignedNumericChecks",3,"maxAbsolute",maxError,"withholdingChecks",4)));
    }

    private static List<Bar> grid(Interval interval,boolean flat) {
        var series=new Series(EDITION,EDITION,EDITION,interval,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"fixture-raw","calendar-fixture");
        var minutes=interval.duration().toMinutes();
        var rows=new ArrayList<Bar>();
        double open=100;
        for (int slot=0;slot<30/minutes;slot++) {
            var from=START.plus(interval.duration().multipliedBy(slot));
            var to=from.plus(interval.duration());
            var finalMinute=(slot+1)*minutes;
            double close=flat?100:100+3*finalMinute%11+finalMinute;
            rows.add(new Bar("ratio-"+interval+"-"+slot,series,EDITION,from,to,to.plusSeconds(1),slot,LocalDate.of(2026,1,1),
                    1,"fixture-30",slot,(int)(30/minutes),open,Math.max(open,close),Math.min(open,close),close,null,true));
            open=close;
        }
        return rows;
    }

    @Test void durableCheckpointRoundTripMatchesIndependentBatchAcrossSessions() {
        var json=com.zerored.sentinel.reference.ReferenceFormat.mapper();
        for (var interval:List.of(Interval.MINUTE,Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES)) {
            var series=new Series(EDITION,EDITION,EDITION,interval,Source.LIVE_SNAPSHOT_BAR,Basis.CASH_RAW,"raw","calendar-a");
            var engine=new TechnicalEngine(Windows.defaults());
            var bars=new java.util.ArrayList<Bar>();
            int slots=375/(int)interval.duration().toMinutes();
            for (int day=0;day<8;day++) {
                var marketDay=START.plusSeconds(day*86400L);
                for (int slot=0;slot<slots;slot++) {
                    if (day==4&&slot==1) continue;
                    long sequence=(long)day*slots+slot;
                    var openAt=marketDay.plus(interval.duration().multipliedBy(slot));
                    var closeAt=openAt.plus(interval.duration());
                    double open=100+(sequence%31)*.125;
                    double close=open+(sequence%7-3)*.07;
                    bars.add(new Bar("seed/"+sequence,series,EDITION,openAt,closeAt,closeAt.plusNanos(1000),sequence,
                            java.time.LocalDate.ofInstant(openAt,java.time.ZoneOffset.UTC),day,"regular",slot,slots,
                            open,Math.max(open,close)+1,Math.min(open,close)-1,close,
                            day==3&&slot==2?null:100+sequence,true,375));
                }
            }
            var state=engine.start(series);
            int halfway=bars.size()/2;
            bars.subList(0,halfway).forEach(state::accept);
            var saved=json.readValue(json.writeValueAsBytes(state.checkpoint()),TechnicalEngine.Checkpoint.class);
            var restarted=engine.restore(saved);
            restarted.accept(bars.get(halfway-1));
            for (int index=halfway;index<bars.size();index++) {
                var bar=bars.get(index);
                restarted.accept(bar);
                if (index%slots!=0&&index!=bars.size()-1) continue;
                var cut=new Cut(bar.to(),bar.available().plusNanos(1000));
                assertThat(restarted.result(cut,100000.0)).containsExactlyElementsOf(
                        engine.batch(series,bars,cut,100000.0));
            }
        }
    }

    @Test void warmedVolumePriorSessionAndRealizedVarianceAgreeWithHandCalculatedPopulation() {
        var windows=Windows.defaults();
        int days=windows.volumeSessions();
        var series=new Series(EDITION,EDITION,EDITION,Interval.FIFTEEN_MINUTES,Source.LIVE_SNAPSHOT_BAR,
                Basis.CASH_RAW,"fixture-exact-interval-volume","calendar-fixture");
        var engine=new TechnicalEngine(windows,new Annualization("fixture-calendar-edition",250,60));
        var bars=new ArrayList<Bar>();
        for (int day=0;day<=days;day++) {
            var start=START.plusSeconds(day*86400L);
            for (int slot=0;slot<4;slot++) {
                var from=start.plusSeconds(slot*900L);
                var end=from.plusSeconds(900);
                double open=100+day+slot*2;
                long volume=day==days?300+50L*slot:100+10L*day+5L*slot;
                bars.add(new Bar("warm-"+day+"-"+slot,series,EDITION,from,end,end.plusSeconds(1),day*4L+slot,
                        LocalDate.ofInstant(from,java.time.ZoneOffset.UTC),day,"comparable",slot,4,open,open+3,open-1,
                        open+2,volume,true,60));
            }
        }
        var second=bars.get(days*4+1);
        var partial=map(engine.batch(series,bars,new Cut(second.to(),second.available().plusSeconds(1)),null));
        assertThat(partial.get("median_slot_interval/"+days).value()).isEqualByComparingTo("200");
        assertThat(partial.get("median_slot_cumulative/"+days).value()).isEqualByComparingTo("395");
        assertThat(partial.get("interval_rvol/"+days).value()).isEqualByComparingTo("1.75");
        assertThat(partial.get("rvol/"+days).value().doubleValue()).isCloseTo(650.0/395,within(1e-12));
        assertThat(partial.get("previous_high/").value()).isEqualByComparingTo("128");
        assertThat(partial.get("previous_low/").value()).isEqualByComparingTo("118");
        assertThat(partial.get("previous_close/").value()).isEqualByComparingTo("127");
        assertThat(partial.get("open_return/").value().doubleValue()).isCloseTo(4.0/120,within(1e-12));
        assertThat(partial.get("prior_close_return/").value().doubleValue()).isCloseTo(-3.0/127,within(1e-12));
        var last=bars.getLast();
        var complete=map(engine.batch(series,bars,new Cut(last.to(),last.available().plusSeconds(1)),null));
        double expected=java.util.stream.IntStream.range(0,4).mapToDouble(slot->Math.pow(Math.log((122+slot*2.0)/(120+slot*2.0)),2)).sum();
        assertThat(complete.get("session_realized_variance/").value().doubleValue()).isCloseTo(expected,within(1e-12));
        assertThat(complete.get("annual_session_realized_volatility/").value().doubleValue())
                .isCloseTo(Math.sqrt(expected*250),within(1e-12));
    }

    @Test void fiftyWarmedCompaniesAcrossAllGridsAndSessionRatios() {
        var engine=new TechnicalEngine(Windows.defaults(),new Annualization("fixture-session-60",250,60));
        for (int name=1;name<=50;name++) {
            var id=new UUID(100,name);
            var grids=new ArrayList<List<Bar>>();
            double[] variance=new double[3];
            Instant end=START.plusSeconds(20*86400L+3600);
            var cut=new Cut(end,end.plusSeconds(2));
            for (var interval:List.of(Interval.MINUTE,Interval.FIVE_MINUTES,Interval.FIFTEEN_MINUTES)) {
                var series=new Series(id,id,id,interval,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"uniform","calendar");
                int step=(int)interval.duration().toMinutes();
                int slots=60/step;
                var bars=new ArrayList<Bar>();
                for (int day=0;day<=20;day++) for (int slot=0;slot<slots;slot++) {
                    var from=START.plusSeconds(86400L*day+slot*step*60L);
                    var to=from.plusSeconds(step*60L);
                    double open=100+name+day+slot*step;
                    double close=open+step;
                    long volume=(day==20?219:100+day)*step;
                    bars.add(new Bar("v-"+name+"-"+step+"-"+day+"-"+slot,series,EDITION,from,to,to.plusSeconds(1),
                            bars.size(),LocalDate.of(2026,1,1).plusDays(day),day+1,"session-60",slot,slots,
                            open,close,open,close,volume,true,60));
                    if (day==20) variance[grids.size()]+=Math.pow(Math.log(close/open),2);
                }
                var result=map(engine.batch(series,bars,cut,null));
                assertThat(result.get("previous_close/").value()).isEqualByComparingTo(Integer.toString(179+name));
                for (var key:List.of("interval_rvol/20","rvol/20"))
                    assertThat(result.get(key).value()).isEqualByComparingTo("2");
                assertThat(result.get("session_realized_variance/").value().doubleValue())
                        .isCloseTo(variance[grids.size()],within(1e-12));
                grids.add(bars.subList(bars.size()-slots,bars.size()));
            }
            var ratios=SessionVarianceRatios.calculate(grids.get(0),grids.get(1),grids.get(2),end.minusSeconds(3600),end,cut);
            var expected=List.of(variance[0]/variance[1],variance[0]/variance[2],variance[1]/variance[2]);
            for (int i=0;i<3;i++) assertThat(ratios.get(i).value().doubleValue()).isCloseTo(expected.get(i),within(1e-12));
        }
    }

    @Test void cutoffMissingSourceAndDeterministicReplayRemainExplicit() {
        var engine=new TechnicalEngine(Windows.defaults());
        var a=daily(0,10,11,9,10);
        var b=daily(1,11,11,11,11);
        var c=daily(2,13,13,13,13);
        var state=engine.start(DAILY);
        state.accept(a);
        state.accept(a);
        state.accept(c);
        assertThat(map(state.result(new Cut(c.to(),c.available().plusSeconds(1)),null)).get("simple_return/").reason())
                .isEqualTo(Reason.WARMUP);
        assertThatThrownBy(()->state.accept(b)).isInstanceOf(IllegalArgumentException.class);
        assertThat(map(engine.batch(DAILY,List.of(a,b),new Cut(b.to(),b.available()),null)).get("simple_return/").value()).isNull();
        assertThatThrownBy(()->state.result(new Cut(c.to(),c.available()),null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void incrementalCutRejectsDelayedEarlierInputEvenWhenHeadIsAlreadyVisible() {
        var first = daily(0, 10, 10, 10, 10);
        var head = daily(1, 11, 11, 11, 11);
        var delayed = new Bar(first.revision(), first.series(), first.referenceEdition(), first.from(), first.to(),
                head.available().plusSeconds(1), first.sequence(), first.date(), first.sessionNumber(), first.sessionShape(),
                first.slot(), first.expectedSlots(), first.open(), first.high(), first.low(), first.close(), first.volume(), true);
        var engine = new TechnicalEngine(Windows.defaults());
        var state = engine.start(DAILY);
        state.accept(delayed);
        state.accept(head);
        var exactBoundary = new Cut(head.to(), delayed.available());
        assertThat(map(engine.batch(DAILY, List.of(delayed, head), exactBoundary, null)).get("simple_return/").value()).isNull();
        assertThatThrownBy(() -> state.result(exactBoundary, null)).isInstanceOf(IllegalArgumentException.class);
        var later = new Cut(head.to(), delayed.available().plusNanos(1000));
        assertThat(state.result(later, null)).isEqualTo(engine.batch(DAILY, List.of(delayed, head), later, null));
        assertThat(map(state.result(later, null)).get("simple_return/").value()).isEqualByComparingTo("0.1");
    }

    @Test void openingRangeUsesContinuousMinutesOnEverySupportedIntradayGrid() {
        for (var interval : List.of(Interval.MINUTE, Interval.FIVE_MINUTES, Interval.FIFTEEN_MINUTES)) {
            var series = new Series(EDITION, EDITION, EDITION, interval, Source.SYNTHETIC_FIXTURE,
                    Basis.CASH_RAW, "fixture-basis", "calendar-fixture");
            int count = (int) (15 / interval.duration().toMinutes());
            var bars = new ArrayList<Bar>();
            for (int slot = 0; slot < count; slot++) {
                var from = START.plus(interval.duration().multipliedBy(slot));
                var until = from.plus(interval.duration());
                bars.add(new Bar("open-" + slot, series, EDITION, from, until, until.plusSeconds(1), slot,
                        LocalDate.of(2026, 1, 1), 1, "regular", slot, 375 / (int) interval.duration().toMinutes(),
                        100, 110, 95, 101, 10L, true));
            }
            var until = START.plusSeconds(900);
            var values = map(new TechnicalEngine(Windows.defaults()).batch(series, bars,
                    new Cut(until, until.plusSeconds(2)), null));
            assertThat(values.get("opening_high/15").value()).as("%s opening high", interval).isEqualByComparingTo("110");
            assertThat(values.get("opening_low/15").value()).as("%s opening low", interval).isEqualByComparingTo("95");
        }
    }

    @Test void independentlySolvedFitAndMidrank() {
        var cut=new Cut(START.plusSeconds(1000),START.plusSeconds(1200));
        var benchmark=new ArrayList<RelativeMath.Return>(); var subject=new ArrayList<RelativeMath.Return>();
        for(int i=0;i<30;i++) {
            Instant from=START.plusSeconds(i*10),to=from.plusSeconds(10);
            benchmark.add(paired("m"+i,from,to,i/100.0));
            subject.add(paired("s"+i,from,to,2*i/100.0+.01));
        }
        var end=cut.market();var from=end.minusSeconds(10);
        var fit=RelativeMath.measured(paired("s",from,end,.53),paired("m",from,end,.25),null,subject,benchmark,
                START.plusSeconds(500),cut,20,1e-14);
        assertThat(fit.eligible()).isEqualTo(30);
        var values=map(fit.values());
        assertThat(values.get("beta/30").value().doubleValue()).isCloseTo(2,within(1e-12));
        assertThat(values.get("residual/30").value().doubleValue()).isCloseTo(.02,within(1e-12));
        assertThat(values.get("pearson/30").value().doubleValue()).isCloseTo(1,within(1e-12));
        assertThat(values.get("relative_peers/").reason()).isEqualTo(Reason.NO_PEERS);
        assertThat(values.get("paired_count/").value()).isEqualByComparingTo("30");
        assertThat(values.get("sample_covariance/30").value().doubleValue()).isCloseTo(.0155,within(1e-12));
        assertThat(values.get("relative_benchmark/").value().doubleValue()).isCloseTo(.28,within(1e-12));
        assertThat(values.get("market_adjusted_return/").value().doubleValue()).isCloseTo(.28,within(1e-12));
        var withPeer=RelativeMath.measured(paired("s",from,end,.53),paired("m",from,end,.25),paired("p",from,end,.20),
                subject,benchmark,START.plusSeconds(500),cut,20,1e-14);
        assertThat(map(withPeer.values()).get("relative_peers/").value().doubleValue()).isCloseTo(.33,within(1e-12));
        var ranks=RelativeMath.rank(List.of(new RelativeMath.Candidate(UUID.randomUUID(),end,cut.knowledge(),BigDecimal.TEN),
                new RelativeMath.Candidate(UUID.randomUUID(),end,cut.knowledge(),BigDecimal.TEN),
                new RelativeMath.Candidate(UUID.randomUUID(),end,cut.knowledge(),BigDecimal.ONE)),cut);
        assertThat(ranks).extracting(RelativeMath.Rank::middleRank).containsExactly(BigDecimal.ONE,new BigDecimal("2.5"),new BigDecimal("2.5"));
    }

    @Test void bookCausalAndCrossedCases() {
        var now=START.plusSeconds(20);
        var valid=visible(9800,10200,now);
        var cut=new Cut(now,now);
        var healthy=Microstructure.inspect(valid,null,cut,Duration.ofSeconds(5));
        var values=map(healthy.measures());
        assertThat(values.get("midpoint/").value()).isEqualByComparingTo("100");
        assertThat(values.get("weighted_midpoint/").value()).isEqualByComparingTo("101");
        assertThat(values.get("imbalance_one/").value()).isEqualByComparingTo("0.5");
        assertThat(values.get("spread_bps/").value()).isEqualByComparingTo("400");
        assertThat(values.get("imbalance_five/").value()).isNull();
        assertThat(values.get("book_age/").value()).isEqualByComparingTo("2");
        assertThat(map(Microstructure.inspect(visible(10500,10200,now),null,cut,Duration.ofSeconds(5)).measures())
                .get("midpoint/").reason()).isEqualTo(Reason.INVALID_INPUT);
        assertThat(map(Microstructure.inspect(valid,null,cut,Duration.ofSeconds(1)).measures()).get("midpoint/").reason())
                .isEqualTo(Reason.STALE);
    }

    @Test void bookSnapshotAndContiguousReportedVolumeMatchHandDerivedExpectedValues() {
        var cutAt=START.plusSeconds(20);
        var previous=visible(9800,10200,cutAt.minusSeconds(2));
        var observation=visible(9800,10200,cutAt).observation();
        var q=observation.quote();
        var source=new Quote(q.token(),q.lastPricePaise(),q.lastTradeQuantity(),q.averagePricePaise(),355,
                q.aggregateBuyQuantity(),q.aggregateSellQuantity(),q.reportedOpenPaise(),q.reportedHighPaise(),
                q.reportedLowPaise(),q.reportedClosePaise(),q.lastTradeAt(),q.exchangeAt(),q.bids(),q.asks());
        var current=new Observation(observation.schemaVersion(),UUID.randomUUID(),observation.indexId(),
                observation.scope(),observation.provider(),new Coordinate(observation.delivery().stream(),2,0),
                observation.instrument(),observation.referenceEdition(),observation.referenceSha256(),observation.rightsId(),
                observation.receivedAt(),observation.retainUntil(),source,observation.session(),observation.fingerprint());
        var currentRow=new Microstructure.Visible(current,cutAt.minusSeconds(1));
        var cut=new Cut(cutAt,cutAt);
        var checked=map(Microstructure.inspect(currentRow,previous,cut,Duration.ofSeconds(5)).measures());
        var exact=java.util.Map.ofEntries(
                java.util.Map.entry("bid/","98"),java.util.Map.entry("ask/","102"),
                java.util.Map.entry("bid_levels/","1"),java.util.Map.entry("ask_levels/","1"),
                java.util.Map.entry("time_from_open/","20"),java.util.Map.entry("time_to_end/","280"),
                java.util.Map.entry("observation_age/","2"),java.util.Map.entry("processing_delay/","1"),
                java.util.Map.entry("provider_average/","101"),java.util.Map.entry("midpoint_displacement/","0.01"),
                java.util.Map.entry("cumulative_volume_delta/","255"));
        exact.forEach((id,number)->{
            assertThat(checked.get(id).reason()).as(id).isNull();
            assertThat(checked.get(id).value()).as(id).isEqualByComparingTo(number);
        });
        assertThat(checked.get("imbalance_total/").value().doubleValue()).isCloseTo(1.0/3,within(1e-12));
        assertThat(checked.get("provider_average_distance/").value().doubleValue()).isCloseTo(-1.0/101,within(1e-12));
        assertThat(checked.get("imbalance_five/").reason()).isEqualTo(Reason.MISSING_INPUT);
        var self=map(Microstructure.inspect(currentRow,currentRow,cut,Duration.ofSeconds(5)).measures());
        assertThat(self.get("cumulative_volume_delta/").reason()).isEqualTo(Reason.INCOMPLETE_WINDOW);
    }

    @Test void volumeBaselinesAndCoverageUsePriorMatchedSessionSlots() {
        var series=new Series(EDITION,EDITION,EDITION,Interval.MINUTE,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"fixture-basis","fixture-calendar");
        var bars=new ArrayList<Bar>();
        for(int day=1;day<=21;day++) {
            for(int slot=0;slot<2;slot++) {
                var from=START.plusSeconds(day*86_400L+60L*slot);
                bars.add(new Bar("volume-"+day+"-"+slot,series,EDITION,from,from.plusSeconds(60),from.plusSeconds(61),
                        day*2L+slot,LocalDate.of(2026,1,1).plusDays(day),day,"two-slots",
                        slot,2,100,101,99,100,day==21?(slot==0?30L:50L):day*(slot+1L),true));
            }
        }
        var tail=bars.getLast();
        var cut=new Cut(tail.to(),tail.available().plusSeconds(1));
        var engine=new TechnicalEngine(Windows.defaults());
        var scored=map(engine.batch(series,bars,cut,null));
        assertThat(scored.get("expected/").value()).isEqualByComparingTo("2");
        assertThat(scored.get("available/").value()).isEqualByComparingTo("2");
        assertThat(scored.get("missing/").value()).isEqualByComparingTo("0");
        assertThat(scored.get("median_slot_interval/20").value()).isEqualByComparingTo("21");
        assertThat(scored.get("median_slot_cumulative/20").value()).isEqualByComparingTo("31.5");
        assertThat(scored.get("interval_rvol/20").value().doubleValue()).isCloseTo(50.0/21,within(1e-12));
        assertThat(scored.get("rvol/20").value().doubleValue()).isCloseTo(80.0/31.5,within(1e-12));
        bars.remove(bars.size()-2);
        var gap=map(engine.batch(series,bars,cut,null));
        assertThat(gap.get("available/").value()).isEqualByComparingTo("1");
        assertThat(gap.get("missing/").value()).isEqualByComparingTo("1");
        assertThat(gap.get("rvol/20").reason()).isEqualTo(Reason.MISSING_INPUT);
    }

    @Test void priceVolumeIlliquidityMatchesTelescopingReturnOverTurnover() {
        var series=new Series(EDITION,EDITION,EDITION,Interval.MINUTE,Source.SYNTHETIC_FIXTURE,Basis.CASH_RAW,"fixture-basis","fixture-calendar");
        var bars=new ArrayList<Bar>();
        for(int slot=0;slot<=20;slot++) {
            var from=START.plusSeconds(60L*slot);
            double price=100+slot;
            bars.add(new Bar("liquidity-"+slot,series,EDITION,from,from.plusSeconds(60),from.plusSeconds(61),slot,
                    LocalDate.of(2026,1,1),1,"one",slot,21,price,price,price,price,10L,true));
        }
        var last=bars.getLast();
        var cut=new Cut(last.to(),last.available().plusSeconds(1));
        var actual=map(new TechnicalEngine(Windows.defaults()).batch(series,bars,cut,null));
        var result=actual.get("illiquidity_proxy/20");
        assertThat(result.definition().unit()).isEqualTo("return/INR");
        assertThat(result.reason()).isNull();
        assertThat(result.value().doubleValue()).isCloseTo((1.0/100-1.0/120)/200,within(1e-14));
    }

    @Test void lockedContinuousBookWithholdsPricesAndProxies() {
        var now=START.plusSeconds(20);
        var view=Microstructure.inspect(visible(10000,10000,now),null,new Cut(now,now),Duration.ofSeconds(5));
        assertThat(view.bookQuality()).isEqualTo("LOCKED");
        assertThat(map(view.measures()).get("spread/").reason()).isEqualTo(Reason.INVALID_INPUT);
        assertThat(map(view.measures()).get("weighted_midpoint/").value()).isNull();
    }

    @Test void bookDiagnosticsSeparateTradeAgeFromQuoteAndKeepExtremeDepthExact() {
        var now=START.plusSeconds(20);
        var input=visible(9800,10200,now);
        var observation=input.observation();
        var quote=observation.quote();
        var noTrade=withDepth(input,depth(9800,Long.MAX_VALUE),depth(10200,Long.MAX_VALUE),now.minusSeconds(12));
        var result=Microstructure.inspect(noTrade,null,new Cut(now,now),Duration.ofSeconds(5));
        var measures=map(result.measures());
        assertThat(result.bookQuality()).isEqualTo("SHALLOW");
        assertThat(measures.get("last_trade_age/").value()).isEqualByComparingTo("11");
        assertThat(measures.get("provider_average_distance/").reason()).isEqualTo(Reason.STALE);
        assertThat(measures.get("provider_average/").value()).isEqualByComparingTo("101");
        assertThat(measures.get("displayed_bid_shares/").value()).isEqualByComparingTo(Long.toString(Long.MAX_VALUE));
        assertThat(measures.get("displayed_ask_orders/").definition().unit()).isEqualTo("orders");
        assertThat(measures.get("microprice_difference/").value()).isEqualByComparingTo("0");
        assertThat(measures.get("spread_fraction/").value()).isEqualByComparingTo("0.04");

        var overflow=new ArrayList<>(depth(9800,Long.MAX_VALUE));
        overflow.set(1,new Depth(1,9700,1));
        var invalid=withDepth(input,overflow,quote.asks(),quote.lastTradeAt());
        var invalidMeasures=map(Microstructure.inspect(invalid,null,new Cut(now,now),Duration.ofSeconds(5)).measures());
        assertThat(invalidMeasures.get("displayed_bid_shares/").reason()).isEqualTo(Reason.INVALID_INPUT);
        assertThat(invalidMeasures.get("midpoint/").value()).isNull();
        var beforeWitness=new Cut(now.minusSeconds(2),input.durableAt());
        var invisible=map(Microstructure.inspect(input,null,beforeWitness,Duration.ofSeconds(5)).measures());
        assertThat(invisible.get("midpoint/").reason()).isEqualTo(Reason.UNQUALIFIED_SOURCE);
    }

    private static Microstructure.Visible withDepth(Microstructure.Visible visible,List<Depth> bids,List<Depth> asks,Instant trade) {
        var a=visible.observation();
        var q=a.quote();
        var quote=new Quote(q.token(),q.lastPricePaise(),q.lastTradeQuantity(),q.averagePricePaise(),q.cumulativeVolume(),
                q.aggregateBuyQuantity(),q.aggregateSellQuantity(),q.reportedOpenPaise(),q.reportedHighPaise(),q.reportedLowPaise(),
                q.reportedClosePaise(),trade,q.exchangeAt(),bids,asks);
        return new Microstructure.Visible(new Observation(a.schemaVersion(),a.id(),a.indexId(),a.scope(),a.provider(),
                a.delivery(),a.instrument(),a.referenceEdition(),a.referenceSha256(),a.rightsId(),a.receivedAt(),
                a.retainUntil(),quote,a.session(),a.fingerprint()),visible.durableAt());
    }

    private static Microstructure.Visible visible(int bid,int ask,Instant now) {
        var session=new SessionWindow(Phase.CONTINUOUS,START,START.plusSeconds(300),"fixture","one","fixture");
        var stream=new Stream(new Lease(Scope.SYNTHETIC,EDITION,1),1,1,EDITION);
        var binding=new Binding(257,EDITION,EDITION,EDITION,EDITION,"ZZ","ABC","fixture",null);
        var q=new Quote(257,10000,1,10100,100,100,50,10000,10100,9900,10000,
                now.minusSeconds(3),now.minusSeconds(3),depth(bid,300),depth(ask,100));
        var ob=new Observation(1,EDITION,"NIFTY_50",Scope.SYNTHETIC,"KITE",new Coordinate(stream,1,0),
                binding,EDITION,"fixture","fixture",now.minusSeconds(2),now.plusSeconds(100),q,session,"fixture");
        return new Microstructure.Visible(ob,now.minusSeconds(1));
    }

    private static List<Depth> depth(int price,long quantity) {
        var empty=new Depth(0,null,0);
        return List.of(new Depth(quantity,price,1),empty,empty,empty,empty);
    }

    private static RelativeMath.Return paired(String id,Instant from,Instant to,double result) {
        return new RelativeMath.Return(id,from,to,to.plusSeconds(1),"minute","fixture",result);
    }

    static Bar daily(int i,double open,double high,double low,double close) {
        return daily(i,open,high,low,close,0);
    }

    static Bar daily(int i,double open,double high,double low,double close,int comparableMinutes) {
        var start=START.plusSeconds(i*86_400L);
        return new Bar("daily-"+i,DAILY,EDITION,start,start.plusSeconds(21600),start.plusSeconds(21601),i,
                LocalDate.of(2026,1,1).plusDays(i),i,"daily",0,1,open,high,low,close,100L,true,comparableMinutes);
    }

    private static double decimal(tools.jackson.databind.JsonNode text) {return new BigDecimal(text.asString()).doubleValue();}

    static java.util.Map<String,Result> map(List<Result> list) {
        var output=new java.util.HashMap<String,Result>();
        for(var value:list)output.put(value.definition().key()+"/"+(value.window()==null?"":value.window()),value);
        return output;
    }
}
