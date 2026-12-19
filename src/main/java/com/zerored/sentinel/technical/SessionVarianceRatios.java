
package com.zerored.sentinel.technical;

import java.time.Instant;
import java.util.List;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.Measures.Output;
import com.zerored.sentinel.intelligence.Measures.Reason;
import com.zerored.sentinel.intelligence.Measures.Result;

import static com.zerored.sentinel.technical.TechnicalInputs.*;
import static com.zerored.sentinel.technical.TechnicalMetric.*;

/** Complete-session variance ratios on common opening and closing time anchors. */
final class SessionVarianceRatios {
    private record Grid(Series series,java.util.UUID edition,Instant from,Instant to,double firstOpen,double lastClose,double variance) {}

    private SessionVarianceRatios() {}

    static List<Result> calculate(List<Bar> minute,List<Bar> five,List<Bar> fifteen,Instant start,Instant end,Cut cut) {
        var oneGrid=grid(minute,Interval.MINUTE,start,end,cut);
        var fiveGrid=grid(five,Interval.FIVE_MINUTES,start,end,cut);
        var fifteenGrid=grid(fifteen,Interval.FIFTEEN_MINUTES,start,end,cut);
        var out=new Output();
        ratio(out,SESSION_VARIANCE_RATIO_1M_5M,oneGrid,fiveGrid);
        ratio(out,SESSION_VARIANCE_RATIO_1M_15M,oneGrid,fifteenGrid);
        ratio(out,SESSION_VARIANCE_RATIO_5M_15M,fiveGrid,fifteenGrid);
        return out.list();
    }

    private static Grid grid(List<Bar> bars,Interval interval,Instant start,Instant end,Cut cut) {
        if (bars.isEmpty()||!end.equals(cut.market())) return null;
        var first=bars.getFirst();
        if (first.series().interval()!=interval||first.series().basis()==Basis.UNQUALIFIED||!first.from().equals(start)
                ||!bars.getLast().to().equals(end)||bars.size()!=first.expectedSlots()) return null;
        double previous=first.open();
        double variance=0;
        var expected=start;
        for (int i=0;i<bars.size();i++) {
            var bar=bars.get(i);
            if (!bar.complete()||!cut.admits(bar)||!first.series().equals(bar.series())||!first.referenceEdition().equals(bar.referenceEdition())
                    ||bar.slot()!=i||bar.expectedSlots()!=bars.size()||bar.sessionNumber()!=first.sessionNumber()
                    ||!bar.date().equals(first.date())||!bar.sessionShape().equals(first.sessionShape())
                    ||!bar.from().equals(expected)||!bar.to().equals(expected.plus(interval.duration()))) return null;
            double log=TechnicalEngine.logRatio(bar.close(),previous);
            variance+=log*log;
            previous=bar.close();
            expected=bar.to();
        }
        return new Grid(first.series(),first.referenceEdition(),start,end,first.open(),bars.getLast().close(),variance);
    }

    private static void ratio(Output out,TechnicalMetric metric,Grid left,Grid right) {
        var reason=left==null||right==null?Reason.INCOMPLETE_WINDOW:null;
        if (reason==null&&!compatible(left,right)) reason=Reason.INCOMPATIBLE_BASIS;
        if (reason==null&&(!(right.variance()>0)||!Double.isFinite(right.variance()))) reason=Reason.INVALID_DENOMINATOR;
        double ratio=reason==null?left.variance()/right.variance():Double.NaN;
        out.add(metric.definition,null,ratio,reason==null?Reason.INVALID_INPUT:reason);
    }

    private static boolean compatible(Grid a,Grid b) {
        var left=a.series();
        var right=b.series();
        return left.company().equals(right.company())&&left.security().equals(right.security())&&left.listing().equals(right.listing())
                &&left.source()==right.source()&&left.basis()==right.basis()
                &&left.basisEdition().equals(right.basisEdition())&&left.calendarEdition().equals(right.calendarEdition())
                &&a.edition().equals(b.edition())&&a.from().equals(b.from())&&a.to().equals(b.to())
                &&a.firstOpen()==b.firstOpen()&&a.lastClose()==b.lastClose();
    }
}
