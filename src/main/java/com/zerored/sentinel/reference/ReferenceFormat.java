package com.zerored.sentinel.reference;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

public final class ReferenceFormat {
    public static final int MAX_DECIMAL_SCALE = 18;
    public static final int MAX_INTEGER_DIGITS = 20;
    public static final String LABEL = "[A-Za-z0-9][A-Za-z0-9:._/-]{0,119}";
    public static final String CODE = "[A-Z][A-Z0-9_]{0,19}";
    public static final String SYMBOL = "[A-Z0-9][A-Z0-9&_.-]{0,39}";
    public static final String TOKEN = "[A-Za-z0-9][A-Za-z0-9:_.-]{0,63}";
    public static final String HEX_SHA = "[a-f0-9]{64}";

    private static final Instant MIN_INSTANT = Instant.parse("1900-01-01T00:00:00Z");
    private static final Instant MAX_INSTANT = Instant.parse("2200-01-01T00:00:00Z");

    private ReferenceFormat() {}

    public static JsonMapper mapper() {
        var factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32)
                        .maxNumberLength(80).maxStringLength(2048).build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        return JsonMapper.builder(factory)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .withCoercionConfig(LogicalType.Textual, text -> text
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .withCoercionConfig(LogicalType.DateTime, time -> time
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
                .build();
    }

    public static boolean matches(String value, String expression) {
        return value != null && value.matches(expression);
    }

    public static boolean numeric(BigDecimal value) {
        if (value == null) return true;
        if ((long) value.precision() - value.scale() > MAX_INTEGER_DIGITS && value.signum() != 0) return false;
        return value.stripTrailingZeros().scale() <= MAX_DECIMAL_SCALE;
    }

    public static boolean instant(Instant value) {
        return value != null && value.getNano() % 1000 == 0
                && !value.isBefore(MIN_INSTANT) && value.isBefore(MAX_INSTANT);
    }

    public static Instant now(Clock clock) {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    public static Instant ceiling(Clock clock) {
        var observed = clock.instant();
        var micros = observed.truncatedTo(ChronoUnit.MICROS);
        return micros.equals(observed) ? micros : micros.plus(1, ChronoUnit.MICROS);
    }

    static boolean isin(String value, ReferenceData.Scope scope) {
        if (!matches(value, "[A-Z]{2}[A-Z0-9]{9}[0-9]")
                || (scope == ReferenceData.Scope.SYNTHETIC) != value.startsWith("ZZ")) {
            return false;
        }
        var digits = new StringBuilder(24);
        for (char c : value.toCharArray()) {
            digits.append(Character.digit(c, 36));
        }
        int sum = 0;
        boolean doubleDigit = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
            int term = doubleDigit ? 2 * digit : digit;
            sum += term > 9 ? term - 9 : term;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }
}
