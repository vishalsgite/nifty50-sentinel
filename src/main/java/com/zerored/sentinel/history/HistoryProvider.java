package com.zerored.sentinel.history;

import java.time.Duration;

public interface HistoryProvider extends AutoCloseable {
    History.Batch fetch(History.Window request) throws Failure, InterruptedException;

    @Override default void close() {}

    enum Error { RATE_LIMITED, TRANSIENT, SESSION_UNAVAILABLE, SESSION_CHANGED, UNAVAILABLE, INVALID_RESPONSE }

    final class Failure extends Exception {
        private final Error error;
        private final Duration retryAfter;

        public Failure(Error error) { this(error, Duration.ZERO); }

        public Failure(Error error, Duration retryAfter) {
            super(error.name());
            this.error = error;
            this.retryAfter = retryAfter == null || retryAfter.isNegative() ? Duration.ZERO : retryAfter;
        }

        public Error error() { return error; }
        public Duration retryAfter() { return retryAfter; }
    }
}
