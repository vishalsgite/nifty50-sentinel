package com.zerored.sentinel.technical;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.Measures.Output;
import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.intelligence.Measures.Result;

import static com.zerored.sentinel.intelligence.Measures.Reason.*;
import static com.zerored.sentinel.technical.TechnicalInputs.*;
import static com.zerored.sentinel.technical.TechnicalMetric.*;

public final class TechnicalEngine {
    private static final double UNAVAILABLE = Double.NaN;
    private final Windows windows;
    private final Annualization annualization;

    public TechnicalEngine(Windows windows) { this(windows,null); }
    public TechnicalEngine(Windows windows,Annualization annualization) {
        this.windows=java.util.Objects.requireNonNull(windows);
        this.annualization=annualization;
    }
    public State start(Series series) { return new State(series,windows,annualization); }

    State restore(Checkpoint checkpoint) {
        if (checkpoint.version()!=1) throw new IllegalArgumentException("Unknown technical checkpoint version");
        var state=start(checkpoint.series());
        state.restore(checkpoint);
        return state;
    }

    record Smoothing(double sum,double current,int count) {}
    record SessionState(long id,String shape,int slots,int comparableMinutes,List<Long> interval,List<Long> accumulated,
                        double open,java.time.Instant start,java.time.Instant openingEnd,boolean openingContiguous,
                        double high,double low,double close,double weightedPrices,double realizedVariance,
                        double openingHigh,double openingLow,long volume,int nextSlot,boolean completePath,boolean volumeKnown) {}
    record Checkpoint(int version,Series series,Windows windows,Annualization annualization,List<Point> points,
                      List<Baseline> baselines,List<Smoothing> smoothing,Bar last,java.time.Instant latestAvailability,
                      SessionState session,SessionState prior,Reason unavailable,List<Double> trend) {}

    public List<Result> batch(Series series,List<Bar> bars,Cut cut,Double verifiedFloat) {
        var state = start(series);
        for (var bar : bars) if (cut.admits(bar)) state.accept(bar);
        return state.result(cut,verifiedFloat);
    }

    static final class Smooth {
        private final int period;
        private final double alpha;
        private double sum, current = UNAVAILABLE;
        private int count;

        Smooth(int period,double alpha) { this.period=period; this.alpha=alpha; }

        Smoothing checkpoint() { return new Smoothing(sum,current,count); }

        void restore(Smoothing state) {
            if (state.count()<0||state.count()>period) throw new IllegalArgumentException("Invalid smoothing checkpoint");
            sum=state.sum();
            current=state.current();
            count=state.count();
        }

        double add(double value) {
            if (count<period) {
                sum+=value;
                if (++count==period) current=sum/period;
            } else current += alpha*(value-current);
            return current;
        }
    }

    private record Point(Bar bar,double change,double simple,double log,double overnight,double intraday,
                         double pk,double gk,double rs,double illiquidity) {}
    private record Baseline(String shape, long session, List<Long> interval,List<Long> accumulated) {}

    private static final class Session {
        final long id;
        final String shape;
        final int slots;
        final int comparableMinutes;
        final List<Long> interval = new ArrayList<>();
        final List<Long> accumulated = new ArrayList<>();
        final double open;
        final java.time.Instant start;
        java.time.Instant openingEnd;
        boolean openingContiguous;
        double high,low,close,weightedPrices,realizedVariance;
        double openingHigh = UNAVAILABLE, openingLow = UNAVAILABLE;
        long volume;
        int nextSlot;
        boolean completePath, volumeKnown = true;

        Session(Bar bar) {
            id=bar.sessionNumber(); shape=bar.sessionShape(); slots=bar.expectedSlots();
            comparableMinutes=bar.comparableSessionMinutes();
            open=bar.open(); high=bar.high(); low=bar.low(); close=bar.close();
            start=bar.from();
            openingEnd=start;
            completePath=bar.slot()==0;
            openingContiguous=completePath;
        }

        Session(SessionState saved) {
            id=saved.id();shape=saved.shape();slots=saved.slots();comparableMinutes=saved.comparableMinutes();
            interval.addAll(saved.interval());accumulated.addAll(saved.accumulated());
            open=saved.open();start=saved.start();openingEnd=saved.openingEnd();openingContiguous=saved.openingContiguous();
            high=saved.high();low=saved.low();close=saved.close();weightedPrices=saved.weightedPrices();
            realizedVariance=saved.realizedVariance();openingHigh=saved.openingHigh();openingLow=saved.openingLow();
            volume=saved.volume();nextSlot=saved.nextSlot();completePath=saved.completePath();volumeKnown=saved.volumeKnown();
        }

        SessionState checkpoint() {
            return new SessionState(id,shape,slots,comparableMinutes,new ArrayList<>(interval),new ArrayList<>(accumulated),
                    open,start,openingEnd,openingContiguous,high,low,close,weightedPrices,realizedVariance,
                    openingHigh,openingLow,volume,nextSlot,completePath,volumeKnown);
        }

        void add(Bar bar,int opening) {
            if (bar.slot()!=nextSlot || slots!=bar.expectedSlots() || comparableMinutes!=bar.comparableSessionMinutes() || !shape.equals(bar.sessionShape())) completePath=false;
            double periodReturn=logRatio(bar.close(),bar.slot()==0?bar.open():close);
            realizedVariance+=periodReturn*periodReturn;
            nextSlot=bar.slot()+1;
            high=Math.max(high,bar.high()); low=Math.min(low,bar.low()); close=bar.close();
            var openingBoundary=start.plusSeconds(60L*opening);
            if (openingContiguous && bar.from().isBefore(openingBoundary)) {
                openingContiguous=openingEnd.equals(bar.from()) && !bar.to().isAfter(openingBoundary);
                if (openingContiguous) openingEnd=bar.to();
                openingHigh=Double.isNaN(openingHigh)?bar.high():Math.max(openingHigh,bar.high());
                openingLow=Double.isNaN(openingLow)?bar.low():Math.min(openingLow,bar.low());
            }
            if (bar.volume()==null) volumeKnown=false;
            if (volumeKnown) {
                try { volume=Math.addExact(volume,bar.volume()); }
                catch (ArithmeticException overflow) { volumeKnown=false; }
            }
            if (volumeKnown) weightedPrices += (bar.high()/3+bar.low()/3+bar.close()/3)*bar.volume();
            interval.add(bar.volume());
            accumulated.add(volumeKnown?volume:null);
        }

        boolean complete() { return completePath && nextSlot==slots; }
    }

    public static final class State {
        private final Series series;
        private final Windows w;
        private final Annualization annualization;
        private final int capacity;
        private final ArrayDeque<Point> points = new ArrayDeque<>();
        private final ArrayDeque<Baseline> baselines = new ArrayDeque<>();
        private final Map<Integer,Smooth> averages = new LinkedHashMap<>();
        private Smooth gain,loss,atr,trDirection,up,down,adx,fast,slow,signal;
        private double lastTr,lastUp,lastDown,lastDx,lastPlus,lastMinus,macd;
        private Bar last;
        private java.time.Instant latestAvailability;
        private Session session,prior;
        private Reason unavailable = WARMUP;

        private State(Series series,Windows windows,Annualization annualization) {
            this.series=java.util.Objects.requireNonNull(series);
            w=windows;
            this.annualization=annualization;
            capacity=1+Math.max(512,Math.max(w.volatility(),w.trailing()));
            reset();
        }

        public void accept(Bar bar) {
            if (!series.equals(bar.series())) throw new IllegalArgumentException("Mixed series or price basis");
            if (last!=null && last.revision().equals(bar.revision())) {
                if (!last.equals(bar)) throw new IllegalArgumentException("Conflicting source revision");
                return;
            }
            if (last!=null && (bar.sequence()<=last.sequence() || bar.from().isBefore(last.to()))) {
                throw new IllegalArgumentException("Nonmonotonic technical input; replay a corrected prefix");
            }
            boolean newSession=session==null||session.id!=bar.sessionNumber();
            boolean sameSegment=last!=null && last.to().equals(bar.from()) && !newSession;
            boolean dailyAdjacent=last!=null && series.interval()==Interval.DAILY && bar.sessionNumber()==last.sessionNumber()+1;
            boolean consecutive=last!=null && last.complete() && bar.sequence()==last.sequence()+1 && (sameSegment||dailyAdjacent);
            if (!consecutive) reset();
            if (newSession) {
                if (session!=null && bar.sessionNumber()>session.id+1) baselines.clear();
                prior=session!=null&&session.complete()&&session.id+1==bar.sessionNumber()?session:null;
                if (prior!=null && prior.volumeKnown) {
                    var baseline=new Baseline(session.shape,session.id,List.copyOf(session.interval),List.copyOf(session.accumulated));
                    if (baselines.size()==w.volumeSessions()*4) baselines.removeFirst();
                    baselines.addLast(baseline);
                }
                session=new Session(bar);
            } else if (!consecutive) session.completePath=false;
            last=bar;
            if (latestAvailability == null || bar.available().isAfter(latestAvailability)) {
                latestAvailability = bar.available();
            }
            unavailable=series.basis()==Basis.UNQUALIFIED?INCOMPATIBLE_BASIS:INCOMPLETE_WINDOW;
            if (!bar.complete() || series.basis()==Basis.UNQUALIFIED) {
                session.completePath=false;
                reset();
                return;
            }
            session.add(bar,w.opening());
            Point previous=points.peekLast();
            Bar before=previous==null?null:previous.bar();
            double change=before==null?UNAVAILABLE:bar.close()-before.close();
            double simple=before==null?UNAVAILABLE:ratioReturn(bar.close(),before.close());
            double log=before==null?UNAVAILABLE:logRatio(bar.close(),before.close());
            double intraday=logRatio(bar.close(),bar.open());
            double highOpen=logRatio(bar.high(),bar.open()), lowOpen=logRatio(bar.low(),bar.open());
            double range=logRatio(bar.high(),bar.low());
            double pk=range*range/(4*Math.log(2));
            double gk=.5*range*range-(2*Math.log(2)-1)*intraday*intraday;
            double rs=highOpen*logRatio(bar.high(),bar.close())+lowOpen*logRatio(bar.low(),bar.close());
            double ill=before==null||bar.volume()==null||bar.volume()==0?UNAVAILABLE:Math.abs(simple)/(bar.close()*bar.volume());
            if (points.size()==capacity) points.removeFirst();
            points.addLast(new Point(bar,change,simple,log,newSession?logRatio(bar.open(),before==null?UNAVAILABLE:before.close()):UNAVAILABLE,
                    intraday,pk,gk,rs,ill));
            averages.values().forEach(s -> s.add(bar.close()));
            macd=fast.add(bar.close())-slow.add(bar.close());
            if (Double.isFinite(macd)) signal.add(macd);
            if (before!=null) {
                gain.add(Math.max(change,0)); loss.add(Math.max(-change,0));
                lastTr=Math.max(bar.high()-bar.low(),Math.max(Math.abs(bar.high()-before.close()),Math.abs(bar.low()-before.close())));
                double u=bar.high()-before.high(), d=before.low()-bar.low();
                lastUp=u>d&&u>0?u:0;
                lastDown=d>u&&d>0?d:0;
                atr.add(lastTr);
                double tr=trDirection.add(lastTr), p=up.add(lastUp), m=down.add(lastDown);
                lastPlus=tr==0?0:100*p/tr; lastMinus=tr==0?0:100*m/tr;
                lastDx=lastPlus+lastMinus==0?0:100*Math.abs(lastPlus-lastMinus)/(lastPlus+lastMinus);
                if (Double.isFinite(lastDx)) adx.add(lastDx);
            }
            unavailable=WARMUP;
        }

        private void reset() {
            points.clear();
            averages.clear();
            for (int n:w.averages()) averages.put(n,new Smooth(n,2.0/(n+1)));
            gain=wilder(w.rsi()); loss=wilder(w.rsi()); atr=wilder(w.atr());
            trDirection=wilder(w.adx()); up=wilder(w.adx()); down=wilder(w.adx()); adx=wilder(w.adx());
            fast=new Smooth(w.fast(),2.0/(w.fast()+1)); slow=new Smooth(w.slow(),2.0/(w.slow()+1));
            signal=new Smooth(w.signal(),2.0/(w.signal()+1));
            lastTr=lastUp=lastDown=lastDx=lastPlus=lastMinus=macd=UNAVAILABLE;
        }

        Checkpoint checkpoint() {
            return new Checkpoint(1,series,w,annualization,List.copyOf(points),List.copyOf(baselines),
                    smoothers().stream().map(Smooth::checkpoint).toList(),last,latestAvailability,
                    session==null?null:session.checkpoint(),prior==null?null:prior.checkpoint(),unavailable,
                    List.of(lastTr,lastUp,lastDown,lastDx,lastPlus,lastMinus,macd));
        }

        private List<Smooth> smoothers() {
            var result=new ArrayList<>(averages.values());
            result.addAll(List.of(gain,loss,atr,trDirection,up,down,adx,fast,slow,signal));
            return result;
        }

        private void restore(Checkpoint saved) {
            var smoothers=smoothers();
            if (!w.equals(saved.windows())||!java.util.Objects.equals(annualization,saved.annualization())
                    ||saved.points().size()>capacity||saved.baselines().size()>w.volumeSessions()*4
                    ||saved.smoothing().size()!=smoothers.size()||saved.trend().size()!=7) {
                throw new IllegalArgumentException("Incompatible technical checkpoint");
            }
            for (int i=0;i<smoothers.size();i++) smoothers.get(i).restore(saved.smoothing().get(i));
            points.addAll(saved.points());
            baselines.addAll(saved.baselines());
            last=saved.last();
            latestAvailability=saved.latestAvailability();
            session=saved.session()==null?null:new Session(saved.session());
            prior=saved.prior()==null?null:new Session(saved.prior());
            unavailable=saved.unavailable();
            var trend=saved.trend();
            lastTr=trend.get(0);lastUp=trend.get(1);lastDown=trend.get(2);lastDx=trend.get(3);
            lastPlus=trend.get(4);lastMinus=trend.get(5);macd=trend.get(6);
        }

        public List<Result> result(Cut cut,Double verifiedFloat) {
            if (last != null && (last.to().isAfter(cut.market()) || !latestAvailability.isBefore(cut.knowledge()))) {
                throw new IllegalArgumentException("State contains evidence beyond cutoff");
            }
            var out=new Output();
            var rows=points.toArray(Point[]::new);
            Point end=rows.length==0?null:rows[rows.length-1];
            double close=end==null?UNAVAILABLE:end.bar().close();
            double change=end==null?UNAVAILABLE:end.change(), simple=end==null?UNAVAILABLE:end.simple();
            put(out,PRICE_CHANGE,null,change); put(out,SIMPLE_RETURN,null,simple);
            put(out,PERCENT_CHANGE,null,100*simple); put(out,LOG_RETURN,null,end==null?UNAVAILABLE:end.log());
            for (int n:w.momentum()) {
                put(out,MOMENTUM,n,rows.length>n?ratioReturn(close,rows[rows.length-1-n].bar().close()):UNAVAILABLE);
                put(out,CUMULATIVE_RETURN,n,rows.length>n?Math.expm1(sum(rows,n,Point::log)):UNAVAILABLE);
            }
            for (int n:w.averages()) {
                double average=mean(rows,n,x -> x.bar().close());
                put(out,SMA,n,average); put(out,SMA_DISTANCE,n,ratioReturn(close,average));
                double ema=averages.get(n).current;
                put(out,EMA,n,ema); put(out,EMA_DISTANCE,n,ratioReturn(close,ema));
            }
            put(out,MACD,w.slow(),macd); put(out,MACD_SIGNAL,w.signal(),signal.current);
            put(out,MACD_HISTOGRAM,w.signal(),macd-signal.current); put(out,MACD_NORMALIZED,w.slow(),macd/close);
            put(out,MACD_HISTOGRAM_NORMALIZED,w.signal(),(macd-signal.current)/close);
            put(out,RSI,w.rsi(),gain.current+loss.current==0?50:100*gain.current/(gain.current+loss.current));
            put(out,TRUE_RANGE,null,lastTr); put(out,ATR,w.atr(),atr.current); put(out,ATR_NORMALIZED,w.atr(),atr.current/close);
            put(out,PLUS_DM,null,lastUp); put(out,MINUS_DM,null,lastDown); put(out,PLUS_DI,w.adx(),lastPlus);
            put(out,MINUS_DI,w.adx(),lastMinus); put(out,DX,w.adx(),lastDx); put(out,ADX,w.adx(),adx.current);
            distribution(out,rows,close);
            range(out,rows,close);
            session(out,end,close,verifiedFloat);
            return out.list();
        }

        private void distribution(Output out,Point[] rows,double close) {
            int n=w.bands();
            double avg=mean(rows,n,x -> x.bar().close()), ss=m2(rows,n,x -> x.bar().close());
            double pop=ss/n, sd=Math.sqrt(pop);
            put(out,ROLLING_MEAN,n,avg); put(out,PRICE_POP_VARIANCE,n,pop);
            put(out,PRICE_SAMPLE_VARIANCE,n,ss/(n-1)); put(out,PRICE_SD,n,sd);
            put(out,BOLLINGER_UPPER,n,avg+2*sd); put(out,BOLLINGER_LOWER,n,avg-2*sd); put(out,BOLLINGER_WIDTH,n,4*sd/avg);
            out.add(PRICE_Z_SCORE.definition,n,(close-avg)/sd,sd==0?INVALID_DENOMINATOR:unavailable);
            int v=w.volatility();
            double rv=series.interval().daily()?UNAVAILABLE:sum(rows,v,x -> x.log()*x.log());
            out.add(REALIZED_VARIANCE.definition,v,rv,series.interval().daily()?NOT_APPLICABLE:unavailable);
            out.add(REALIZED_VOLATILITY.definition,v,Math.sqrt(rv),series.interval().daily()?NOT_APPLICABLE:unavailable);
            var rangeWindows=new java.util.TreeSet<Integer>();
            rangeWindows.add(v);
            if (series.interval().daily()) rangeWindows.addAll(w.dailyVolatility());
            for (int period:rangeWindows) volatility(out,rows,period);
            var gapWindows=new java.util.TreeSet<Integer>();
            gapWindows.add(w.yangZhang());
            if (series.interval().daily()) gapWindows.addAll(w.dailyVolatility());
            for (int period:gapWindows) gapVolatility(out,rows,period);
            put(out,ILLIQUIDITY_PROXY,v,mean(rows,v,Point::illiquidity));
        }

        private void volatility(Output out,Point[] rows,int v) {
            double returnM2=m2(rows,v,Point::log);
            put(out,SAMPLE_RETURN_VARIANCE,v,returnM2/(v-1));
            put(out,POPULATION_RETURN_VARIANCE,v,returnM2/v);
            put(out,SAMPLE_RETURN_VOLATILITY,v,Math.sqrt(returnM2/(v-1)));
            estimator(out,PARKINSON_VARIANCE,PARKINSON_VOLATILITY,v,mean(rows,v,Point::pk),unavailable);
            estimator(out,GARMAN_KLASS_VARIANCE,GARMAN_KLASS_VOLATILITY,v,mean(rows,v,Point::gk),unavailable);
            estimator(out,ROGERS_SATCHELL_VARIANCE,ROGERS_SATCHELL_VOLATILITY,v,mean(rows,v,Point::rs),unavailable);
            if (series.interval().daily()) {
                annual(out,ANNUAL_CLOSE_VARIANCE,ANNUAL_CLOSE_VOLATILITY,v,returnM2/(v-1),dailyEligibility(rows,v+1));
                Reason rangeReason=dailyEligibility(rows,v);
                annual(out,ANNUAL_PARKINSON_VARIANCE,ANNUAL_PARKINSON_VOLATILITY,v,mean(rows,v,Point::pk),rangeReason);
                annual(out,ANNUAL_GARMAN_KLASS_VARIANCE,ANNUAL_GARMAN_KLASS_VOLATILITY,v,mean(rows,v,Point::gk),rangeReason);
                annual(out,ANNUAL_ROGERS_SATCHELL_VARIANCE,ANNUAL_ROGERS_SATCHELL_VOLATILITY,v,mean(rows,v,Point::rs),rangeReason);
            }
        }

        private void gapVolatility(Output out,Point[] rows,int y) {
            boolean daily=series.interval().daily();
            double overnight=daily?m2(rows,y,Point::overnight)/(y-1):UNAVAILABLE;
            double openClose=daily?m2(rows,y,Point::intraday)/(y-1):UNAVAILABLE;
            Reason reason=daily?unavailable:NOT_APPLICABLE;
            out.add(OVERNIGHT_RETURN_VARIANCE.definition,y,overnight,reason);
            out.add(OPEN_CLOSE_RETURN_VARIANCE.definition,y,openClose,reason);
            double k=.34/(1.34+(y+1.0)/(y-1));
            double yz=daily?overnight+k*openClose+(1-k)*mean(rows,y,Point::rs):UNAVAILABLE;
            estimator(out,YANG_ZHANG_VARIANCE,YANG_ZHANG_VOLATILITY,y,yz,reason);
            if (daily) annual(out,ANNUAL_YANG_ZHANG_VARIANCE,ANNUAL_YANG_ZHANG_VOLATILITY,y,yz,dailyEligibility(rows,y+1));
        }

        private Reason dailyEligibility(Point[] rows,int periods) {
            if (annualization==null) return UNSUPPORTED;
            if (rows.length<periods) return WARMUP;
            for (int i=rows.length-periods;i<rows.length;i++) {
                if (rows[i].bar().comparableSessionMinutes()!=annualization.regularSessionMinutes()) return INCOMPATIBLE_BASIS;
            }
            return null;
        }

        private void annual(Output out,TechnicalMetric variance,TechnicalMetric volatility,Integer window,
                            double periodVariance,Reason reason) {
            double value=reason==null?periodVariance*annualization.sessionsPerYear():UNAVAILABLE;
            Reason invalid=reason!=null?reason:!Double.isFinite(value)||periodVariance< -1e-15?INVALID_INPUT:null;
            double scaled=invalid==null?Math.max(0,value):UNAVAILABLE;
            out.add(variance.definition,window,scaled,invalid);
            out.add(volatility.definition,window,Math.sqrt(scaled),invalid);
        }

        private void range(Output out,Point[] rows,double close) {
            int n=w.trailing();
            double lo=UNAVAILABLE,hi=UNAVAILABLE;
            if (rows.length>n) {
                lo=Double.POSITIVE_INFINITY; hi=Double.NEGATIVE_INFINITY;
                for(int i=rows.length-1-n;i<rows.length-1;i++) {
                    lo=Math.min(lo,rows[i].bar().low()); hi=Math.max(hi,rows[i].bar().high());
                }
            }
            put(out,PRIOR_LOW,n,lo); put(out,PRIOR_HIGH,n,hi);
            put(out,DISTANCE_PRIOR_LOW,n,ratioReturn(close,lo)); put(out,DISTANCE_PRIOR_HIGH,n,ratioReturn(close,hi));
        }

        private void session(Output out,Point end,double close,Double shares) {
            boolean eligible=session!=null&&session.completePath&&end!=null;
            boolean intraday=!series.interval().daily();
            double realized=intraday&&eligible&&session.complete()?session.realizedVariance:UNAVAILABLE;
            var realizedReason=intraday?INCOMPLETE_WINDOW:NOT_APPLICABLE;
            out.add(SESSION_REALIZED_VARIANCE.definition,null,realized,realizedReason);
            out.add(SESSION_REALIZED_VOLATILITY.definition,null,Math.sqrt(realized),realizedReason);
            Reason annualReason=!intraday?NOT_APPLICABLE:annualization==null?UNSUPPORTED
                    :!Double.isFinite(realized)?INCOMPLETE_WINDOW
                    :session.comparableMinutes!=annualization.regularSessionMinutes()?INCOMPATIBLE_BASIS:null;
            annual(out,ANNUAL_SESSION_REALIZED_VARIANCE,ANNUAL_SESSION_REALIZED_VOLATILITY,null,realized,annualReason);
            double floor=eligible?session.low:UNAVAILABLE, ceiling=eligible?session.high:UNAVAILABLE;
            double sOpen=eligible?session.open:UNAVAILABLE, previous=prior==null?UNAVAILABLE:prior.close;
            put(out,OPEN_RETURN,null,ratioReturn(close,sOpen)); put(out,PRIOR_CLOSE_RETURN,null,ratioReturn(close,previous));
            put(out,OPENING_GAP,null,ratioReturn(sOpen,previous));
            put(out,RANGE,null,ceiling-floor); put(out,NORMALIZED_RANGE,null,(ceiling-floor)/close);
            out.add(RANGE_POSITION.definition,null,(close-floor)/(ceiling-floor),floor==ceiling?INVALID_DENOMINATOR:unavailable);
            put(out,PREVIOUS_HIGH,null,prior==null?UNAVAILABLE:prior.high); put(out,PREVIOUS_LOW,null,prior==null?UNAVAILABLE:prior.low);
            put(out,PREVIOUS_CLOSE,null,previous);
            boolean completeOpening=eligible&&!series.interval().daily()&&session.openingContiguous
                    &&session.openingEnd.equals(session.start.plusSeconds(60L*w.opening()));
            double openingHigh=completeOpening?session.openingHigh:UNAVAILABLE, openingLow=completeOpening?session.openingLow:UNAVAILABLE;
            put(out,OPENING_HIGH,w.opening(),openingHigh); put(out,OPENING_LOW,w.opening(),openingLow);
            put(out,OPENING_BREAK_UP,w.opening(),ratioReturn(close,openingHigh));
            put(out,OPENING_BREAK_DOWN,w.opening(),ratioReturn(close,openingLow));
            Long volume=end==null?null:end.bar().volume();
            boolean hasVolume=eligible&&session.volumeKnown;
            out.add(INTERVAL_VOLUME.definition,null,volume==null?null:java.math.BigDecimal.valueOf(volume),MISSING_INPUT);
            out.add(SESSION_VOLUME.definition,null,hasVolume?java.math.BigDecimal.valueOf(session.volume):null,MISSING_INPUT);
            double medInterval=median(false),medCumulative=median(true);
            put(out,MEDIAN_SLOT_INTERVAL,w.volumeSessions(),medInterval); put(out,MEDIAN_SLOT_CUMULATIVE,w.volumeSessions(),medCumulative);
            out.add(INTERVAL_RVOL.definition,w.volumeSessions(),volume==null?UNAVAILABLE:volume/medInterval,
                    medInterval==0?INVALID_DENOMINATOR:volume==null?MISSING_INPUT:WARMUP);
            out.add(RVOL.definition,w.volumeSessions(),hasVolume?session.volume/medCumulative:UNAVAILABLE,
                    medCumulative==0?INVALID_DENOMINATOR:hasVolume?WARMUP:MISSING_INPUT);
            out.add(TURNOVER_PROXY.definition,null,volume==null?UNAVAILABLE:volume*close,MISSING_INPUT);
            out.add(FLOAT_PARTICIPATION.definition,null,volume!=null&&shares!=null&&positive(shares)?volume/shares:UNAVAILABLE,
                    shares!=null&&!positive(shares)?INVALID_DENOMINATOR:MISSING_INPUT);
            double average=hasVolume&&session.volume>0?session.weightedPrices/session.volume:UNAVAILABLE;
            out.add(CANDLE_AVERAGE_PROXY.definition,null,average,hasVolume?INVALID_DENOMINATOR:MISSING_INPUT);
            out.add(CANDLE_AVERAGE_DISTANCE.definition,null,ratioReturn(close,average),hasVolume?INVALID_DENOMINATOR:MISSING_INPUT);
            put(out,EXPECTED,null,last==null?UNAVAILABLE:last.slot()+1);
            put(out,AVAILABLE,null,session==null?UNAVAILABLE:session.interval.size());
            put(out,MISSING,null,last==null||session==null?UNAVAILABLE:last.slot()+1-session.interval.size());
        }

        private double median(boolean cumulative) {
            if (session==null||last==null) return UNAVAILABLE;
            var values=new long[w.volumeSessions()];
            var it=baselines.descendingIterator();
            int n=0;
            while (it.hasNext()&&n<values.length) {
                var day=it.next();
                if (day.session()<session.id&&day.shape().equals(session.shape)&&day.interval().size()==session.slots) {
                    values[n++]=(cumulative?day.accumulated():day.interval()).get(last.slot());
                }
            }
            if (n<values.length) return UNAVAILABLE;
            Arrays.sort(values);
            return n%2==0?values[n/2-1]/2.0+values[n/2]/2.0:values[n/2];
        }

        private void put(Output out,TechnicalMetric metric,Integer period,double value) {
            out.add(metric.definition,period,value,unavailable);
        }
    }

    private static Smooth wilder(int n) { return new Smooth(n,1.0/n); }
    static double ratioReturn(double a,double b) { return positive(b)?(a-b)/b:UNAVAILABLE; }
    static double logRatio(double a,double b) {
        if (!positive(a)||!positive(b)) return UNAVAILABLE;
        double change=ratioReturn(a,b);
        return Double.isFinite(change)&&change>-.5?Math.log1p(change):Math.log(a)-Math.log(b);
    }
    private static double sum(Point[] rows,int n,java.util.function.ToDoubleFunction<Point> f) {
        if (rows.length<n) return UNAVAILABLE;
        double total=0, error=0;
        for(int i=rows.length-n;i<rows.length;i++) {
            double step=f.applyAsDouble(rows[i])-error, updated=total+step;
            error=(updated-total)-step; total=updated;
        }
        return total;
    }
    private static double mean(Point[] rows,int n,java.util.function.ToDoubleFunction<Point> f) { return sum(rows,n,f)/n; }
    private static double m2(Point[] rows,int n,java.util.function.ToDoubleFunction<Point> f) {
        if (rows.length<n) return UNAVAILABLE;
        double origin=f.applyAsDouble(rows[rows.length-n]);
        var centered=(java.util.function.ToDoubleFunction<Point>)(p -> f.applyAsDouble(p)-origin);
        double avg=mean(rows,n,centered);
        return sum(rows,n,p -> {double d=centered.applyAsDouble(p)-avg; return d*d;});
    }

    private static void estimator(Output out,TechnicalMetric variance,TechnicalMetric volatility,int n,double value,Reason missing) {
        double nonnegative=value>=0?value:value>=-1e-15?0:UNAVAILABLE;
        Reason reason=value< -1e-15?INVALID_INPUT:missing;
        out.add(variance.definition,n,nonnegative,reason);
        out.add(volatility.definition,n,Math.sqrt(nonnegative),reason);
    }
}
