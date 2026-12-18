# Multi-timeframe and session policy

Inputs use qualified 1-, 5- and 15-minute bars and daily bars. Horizon metadata for 1, 5, 15, 25, 30, 60 minutes and remaining session does not create new candle intervals. Opening range uses the configured number of completed input slots, so users bind the interval when interpreting its duration. A gap or unverified session transition resets recursive intraday state. A daily series requires consecutive calendar-qualified sessions for overnight calculations.

The book endpoint describes one fresh, witnessed cash observation and carries phase, source clock quality and conservative age. It excludes noncontinuous windows. Scheduled holidays, special windows and known closures come from the dated calendar file. Missing observations do not establish a security halt.
