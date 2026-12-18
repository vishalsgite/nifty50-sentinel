package com.zerored.sentinel.intelligence;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Measures {
    public static final MathContext PRECISION = MathContext.DECIMAL128;

    private Measures() {}

    public enum Reason {
        WARMUP, MISSING_INPUT, INCOMPLETE_WINDOW, INVALID_DENOMINATOR, INVALID_INPUT, STALE,
        NON_CONTINUOUS, UNQUALIFIED_SOURCE, UNSUPPORTED, UNRESOLVED_ACTION, INCOMPATIBLE_BASIS,
        MISSING_PREDECESSOR, NO_BENCHMARK, NO_PEERS, NOT_APPLICABLE, NO_HISTORICAL_EXPECTATION
    }

    public enum Nature { REPORTED, DERIVED, PROXY, ESTIMATE, DIAGNOSTIC }

    public record Definition(String key, String version, String formula, String unit, Nature nature) {
        public Definition {
            if (key == null || !key.matches("[a-z0-9_]{1,90}") || version == null || formula == null || unit == null
                    || nature == null) throw new IllegalArgumentException("Invalid calculation definition");
        }
    }

    public record Result(Definition definition, Integer window, BigDecimal value, Reason reason) {
        public Result {
            if ((value == null) == (reason == null)) throw new IllegalArgumentException("Result requires one disposition");
        }
    }

    public static final class Output {
        private final Map<String, Result> values = new LinkedHashMap<>();

        public void add(Definition definition, Integer window, double value, Reason missing) {
            add(definition, window, Double.isFinite(value) ? BigDecimal.valueOf(value) : null, missing);
        }

        public void add(Definition definition, Integer window, BigDecimal value, Reason missing) {
            var result = new Result(definition, window, value, value == null ? missing : null);
            String id = definition.key() + "/" + window;
            if (values.putIfAbsent(id,result) != null) throw new IllegalArgumentException("Duplicate calculation " + id);
        }

        public List<Result> list() { return List.copyOf(values.values()); }
    }
}
