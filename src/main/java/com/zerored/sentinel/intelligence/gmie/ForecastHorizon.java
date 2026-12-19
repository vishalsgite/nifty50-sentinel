package com.zerored.sentinel.intelligence.gmie;

/** SNT-00 horizon anchors remain unchanged. Minutes always denote the exact requested elapsed target. */
public enum ForecastHorizon {
    M1(1), M3(3), M5(5), M10(10), M15(15), M25(25), M30(30), M60(60), REMAINING_SESSION(0);

    public static final String VERSION="SNT06R-1";
    private final int minutes;

    ForecastHorizon(int minutes) { this.minutes=minutes; }
    public int minutes() { return minutes; }
    public boolean supportedByGmie() { return minutes>0&&minutes<=25; }
}
