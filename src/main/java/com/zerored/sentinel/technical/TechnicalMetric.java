package com.zerored.sentinel.technical;

import com.zerored.sentinel.intelligence.Measures.Definition;
import com.zerored.sentinel.intelligence.Measures.Nature;

import static com.zerored.sentinel.intelligence.Measures.Nature.*;

public enum TechnicalMetric {
    PRICE_CHANGE("C-Cprev","INR/share"), SIMPLE_RETURN("C/Cprev-1","fraction"),
    PERCENT_CHANGE("100*(C/Cprev-1)","percent"), LOG_RETURN("ln(C/Cprev)","log-return"),
    MOMENTUM("C/C[n]-1","fraction"), CUMULATIVE_RETURN("expm1(sum of n adjacent log returns)","fraction"),
    OPEN_RETURN("C/O_session-1","fraction"), PRIOR_CLOSE_RETURN("C/compatible prior session C-1","fraction"),
    RANGE("H_session-L_session","INR/share"), NORMALIZED_RANGE("(H_session-L_session)/C","fraction"),
    RANGE_POSITION("(C-L_session)/(H_session-L_session)","fraction"),
    PREVIOUS_HIGH("completed prior session high","INR/share"), PREVIOUS_LOW("completed prior session low","INR/share"),
    PREVIOUS_CLOSE("completed prior session close on declared source basis","INR/share"),
    OPENING_GAP("session open / compatible prior source close - 1","fraction"),
    PRIOR_LOW("minimum L of n prior completed bars","INR/share",PROXY), PRIOR_HIGH("maximum H of n prior completed bars","INR/share",PROXY),
    DISTANCE_PRIOR_LOW("C/prior rolling low-1","fraction",PROXY), DISTANCE_PRIOR_HIGH("C/prior rolling high-1","fraction",PROXY),
    OPENING_HIGH("max H over the first n continuous session minutes","INR/share"),
    OPENING_LOW("min L over the first n continuous session minutes","INR/share"),
    OPENING_BREAK_UP("C/opening high-1 after opening range","fraction"), OPENING_BREAK_DOWN("C/opening low-1 after opening range","fraction"),
    SMA("mean of n closes","INR/share"), SMA_DISTANCE("C/SMA-1","fraction"),
    EMA("SMA seed then alpha=2/(n+1) recursive mean","INR/share"), EMA_DISTANCE("C/EMA-1","fraction"),
    MACD("fast EMA minus slow EMA","INR/share"), MACD_SIGNAL("EMA seeded from valid MACD values","INR/share"),
    MACD_HISTOGRAM("MACD minus signal","INR/share"), MACD_NORMALIZED("MACD/C","fraction"),
    MACD_HISTOGRAM_NORMALIZED("(MACD-signal)/C","fraction"),
    RSI("100*Wilder(gain)/(Wilder(gain)+Wilder(loss)); flat 50","index-0-100"),
    TRUE_RANGE("max(H-L,abs(H-Cprev),abs(L-Cprev))","INR/share"),
    ATR("Wilder mean of true ranges","INR/share"), ATR_NORMALIZED("ATR/C","fraction"),
    PLUS_DM("H-Hprev if greater than Lprev-L and positive","INR/share"),
    MINUS_DM("Lprev-L if greater than H-Hprev and positive","INR/share"),
    PLUS_DI("100*Wilder(+DM)/Wilder(TR); flat 0","index-0-100"),
    MINUS_DI("100*Wilder(-DM)/Wilder(TR); flat 0","index-0-100"),
    DX("100*abs(+DI-(-DI))/(+DI+(-DI)); flat 0","index-0-100"), ADX("Wilder mean seeded from valid DX","index-0-100"),
    ROLLING_MEAN("mean of n closes","INR/share"), PRICE_POP_VARIANCE("M2/n of n closes","(INR/share)^2"),
    PRICE_SAMPLE_VARIANCE("M2/(n-1) of n closes","(INR/share)^2"), PRICE_SD("sqrt(M2/n)","INR/share"),
    BOLLINGER_UPPER("mean+2 population SD","INR/share"), BOLLINGER_LOWER("mean-2 population SD","INR/share"),
    BOLLINGER_WIDTH("4 population SD/mean","fraction"), PRICE_Z_SCORE("(C-mean)/population SD","z-score"),
    REALIZED_VARIANCE("sum n squared adjacent intraday log returns","log-return^2/window"),
    REALIZED_VOLATILITY("sqrt(intraday realized variance)","log-return/specified-window"),
    SESSION_REALIZED_VARIANCE("sum squared log returns from first bar open through final continuous-session close","log-return^2/session",DERIVED,"SNT04-3"),
    SESSION_REALIZED_VOLATILITY("sqrt(complete session realized variance)","log-return/session",DERIVED,"SNT04-3"),
    SAMPLE_RETURN_VARIANCE("sample variance of n adjacent log returns","log-return^2/sampling-period",DERIVED,"SNT04-3"),
    POPULATION_RETURN_VARIANCE("population variance of n adjacent log returns","log-return^2/sampling-period",DERIVED,"SNT04-3"),
    OVERNIGHT_RETURN_VARIANCE("sample variance of n daily log(open/previous close) returns","log-return^2/session",DERIVED,"SNT04-3"),
    OPEN_CLOSE_RETURN_VARIANCE("sample variance of n daily log(close/open) returns","log-return^2/session",DERIVED,"SNT04-3"),
    SAMPLE_RETURN_VOLATILITY("sqrt(sample variance of n log returns)","log-return/sampling-period"),
    PARKINSON_VARIANCE("mean of log(H/L)^2/(4 ln 2)","log-return^2/period"),
    PARKINSON_VOLATILITY("sqrt(period Parkinson variance)","log-return/period"),
    GARMAN_KLASS_VARIANCE("mean of 0.5 log(H/L)^2-(2 ln2-1)log(C/O)^2","log-return^2/period"),
    GARMAN_KLASS_VOLATILITY("sqrt(period Garman-Klass variance)","log-return/period"),
    ROGERS_SATCHELL_VARIANCE("mean of log(H/O)log(H/C)+log(L/O)log(L/C)","log-return^2/period"),
    ROGERS_SATCHELL_VOLATILITY("sqrt(period Rogers-Satchell variance)","log-return/period"),
    YANG_ZHANG_VARIANCE("sample overnight variance+k*sample intraday variance+(1-k)*RS; k=.34/(1.34+(n+1)/(n-1))","log-return^2/session"),
    YANG_ZHANG_VOLATILITY("sqrt(Yang-Zhang variance)","log-return/session"),
    INTERVAL_VOLUME("qualified completed candle volume","shares",REPORTED), SESSION_VOLUME("sum qualified slots from session open","shares"),
    CUMULATIVE_VOLUME_DELTA("same-generation contiguous cohort counter change","shares"),
    RVOL("session volume / prior sessions same-slot median","fraction"),
    INTERVAL_RVOL("interval volume / prior sessions same-slot median","fraction"),
    MEDIAN_SLOT_CUMULATIVE("past-only comparable same-slot cumulative median","shares"),
    MEDIAN_SLOT_INTERVAL("past-only comparable same-slot interval median","shares"),
    TURNOVER_PROXY("C*V of qualified candle volume","INR",PROXY), FLOAT_PARTICIPATION("V/applicable share float","fraction"),
    ILLIQUIDITY_PROXY("mean of abs(simple return)/(C*V)","return/INR",PROXY),
    CANDLE_AVERAGE_PROXY("sum((H+L+C)/3*V)/sum(V) from session open","INR/share",PROXY),
    CANDLE_AVERAGE_DISTANCE("C/candle average proxy-1","fraction",PROXY),
    PROVIDER_AVERAGE("provider-reported average traded price","INR/share",REPORTED),
    PROVIDER_AVERAGE_DISTANCE("last traded price/provider average-1","fraction",PROXY),
    BID("same snapshot best bid","INR/share",REPORTED), ASK("same snapshot best ask","INR/share",REPORTED),
    MIDPOINT("(bid+ask)/2","INR/share"), SPREAD("ask-bid","INR/share"), SPREAD_BPS("10000*(ask-bid)/mid","bps"),
    SPREAD_FRACTION("(ask-bid)/mid","fraction",DERIVED,"SNT04-3"),
    DISPLAYED_BID_SHARES("sum of positive validated displayed bid quantities","shares",REPORTED,"SNT04-3"),
    DISPLAYED_ASK_SHARES("sum of positive validated displayed ask quantities","shares",REPORTED,"SNT04-3"),
    DISPLAYED_BID_ORDERS("sum of validated displayed bid order counts","orders",REPORTED,"SNT04-3"),
    DISPLAYED_ASK_ORDERS("sum of validated displayed ask order counts","orders",REPORTED,"SNT04-3"),
    MICROPRICE_DIFFERENCE("weighted midpoint minus midpoint","INR/share",PROXY,"SNT04-3"),
    LAST_TRADE_AGE("market cut minus conservative last-trade source upper bound","seconds",DIAGNOSTIC,"SNT04-3"),
    BID_LEVELS("valid positive displayed bid levels","levels",DIAGNOSTIC), ASK_LEVELS("valid positive displayed ask levels","levels",DIAGNOSTIC),
    IMBALANCE_ONE("(B1-A1)/(B1+A1)","fraction",PROXY), IMBALANCE_FIVE("(sum B-sum A)/(sum B+sum A)","fraction",PROXY),
    IMBALANCE_TOTAL("(reported total buy-total sell)/(total buy+total sell)","fraction",PROXY),
    WEIGHTED_MIDPOINT("(ask*bid size+bid*ask size)/(bid size+ask size)","INR/share",PROXY),
    MIDPOINT_DISPLACEMENT("(weighted midpoint-mid)/mid","fraction",PROXY),
    BOOK_AGE("market cut minus conservative source upper bound","seconds",DIAGNOSTIC),
    OBSERVATION_AGE("market cut minus source upper bound","seconds",DIAGNOSTIC),
    PROCESSING_DELAY("durable witness minus receipt","seconds",DIAGNOSTIC),
    TIME_FROM_OPEN("observed cutoff relative to segment open","seconds",DIAGNOSTIC),
    TIME_TO_END("continuous endpoint minus market cutoff","seconds",DIAGNOSTIC),
    EXPECTED("evidenced expected slots through market cut","slots",DIAGNOSTIC),
    AVAILABLE("contiguous eligible slots found through market cut","slots",DIAGNOSTIC),
    MISSING("expected minus eligible slots","slots",DIAGNOSTIC),
    RELATIVE_BENCHMARK("company return minus benchmark same-cut return","fraction"),
    RELATIVE_PEERS("company return minus qualified same-cut peer return","fraction"),
    MARKET_ADJUSTED_RETURN("company return minus benchmark same-cut return","fraction"),
    SAMPLE_COVARIANCE("aligned past-pair centered cross-product divided by n-1","return^2",ESTIMATE),
    PEARSON("past sample covariance divided by product of sample deviations","fraction",ESTIMATE),
    BETA("past sample covariance divided by benchmark sample variance","coefficient",ESTIMATE),
    RESIDUAL("company return minus intercept minus beta times benchmark return","fraction",ESTIMATE),
    PAIRED_COUNT("eligible aligned past pairs","pairs",DIAGNOSTIC);

    public final Definition definition;

    TechnicalMetric(String formula,String unit) { this(formula,unit,DERIVED); }

    TechnicalMetric(String formula,String unit,Nature nature) {
        this(formula,unit,nature,"SNT04-2");
    }

    TechnicalMetric(String formula,String unit,Nature nature,String version) {
        this.definition = new Definition(name().toLowerCase(java.util.Locale.ROOT),version,formula,unit,nature);
    }
}
