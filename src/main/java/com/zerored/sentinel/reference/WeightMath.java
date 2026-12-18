package com.zerored.sentinel.reference;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static com.zerored.sentinel.reference.ReferenceData.*;

public final class WeightMath {
    private static final BigDecimal HALF = new BigDecimal("0.5");

    private WeightMath() {}

    public record Coverage(int reportedCount, int missingCount, BigDecimal reportedSum, BigDecimal nominalResidual,
                           BigDecimal uncoveredWeight, BigDecimal uncoveredLower, BigDecimal uncoveredUpper,
                           BigDecimal closureTolerance) {}

    public static Coverage coverage(WeightReference reference, List<Member> members, BigDecimal exactTolerance) {
        var weights = fractions(members);
        int missing = members.size() - weights.size();
        if (weights.isEmpty()) return new Coverage(0, missing, null, null, null, null, null, null);
        BigDecimal sum = weights.stream().reduce(ZERO, BigDecimal::add);
        BigDecimal residual = ONE.subtract(sum);
        BigDecimal halfUlp = rounding(reference, weights.size());
        BigDecimal lower = missing == 0 ? ZERO : residual.subtract(halfUlp).max(ZERO);
        BigDecimal upper = missing == 0 ? ZERO : residual.add(halfUlp).min(ONE).max(ZERO);
        return new Coverage(weights.size(), missing, sum, residual, missing == 0 ? ZERO : null,
                lower, upper, exactTolerance.max(halfUlp));
    }

    static List<String> validate(WeightReference reference, List<Member> members, BigDecimal tolerance, int minimumPrecision) {
        var errors = new ArrayList<String>();
        if (reference == null || reference.basis() == null || reference.completeness() == null) {
            return List.of("WEIGHT_REFERENCE_REQUIRED");
        }
        var weights = fractions(members);
        Completeness actual = weights.isEmpty() ? Completeness.MISSING
                : weights.size() == members.size() ? Completeness.COMPLETE : Completeness.PARTIAL;
        if (actual != reference.completeness()) errors.add("WEIGHT_COVERAGE_MISMATCH");
        if (reference.basis() == WeightBasis.UNAVAILABLE) {
            if (actual != Completeness.MISSING || reference.divisor() != null || reference.precision() != null) {
                errors.add("UNAVAILABLE_WEIGHT_HAS_VALUES");
            }
            return errors;
        }
        if (!"DECIMAL_FRACTION".equals(reference.unit())) errors.add("WEIGHTS_REQUIRE_DECIMAL_FRACTIONS");
        if (reference.basis() == WeightBasis.ROUNDED_PUBLISHED) {
            Integer precision = reference.precision();
            if (precision == null || precision < minimumPrecision || precision > ReferenceFormat.MAX_DECIMAL_SCALE) {
                errors.add("INVALID_ROUNDED_PRECISION");
                return errors;
            }
            if (weights.stream().anyMatch(w -> w.stripTrailingZeros().scale() > precision)) {
                errors.add("WEIGHT_PRECISION_EXCEEDED");
            }
        } else if (reference.precision() != null || actual != Completeness.COMPLETE) {
            errors.add("EXACT_BASIS_REQUIRES_COMPLETE_COMPONENTS");
        }

        if (!weights.isEmpty()) {
            var coverage = coverage(reference, members, tolerance);
            if (coverage.reportedSum().compareTo(ONE.add(coverage.closureTolerance())) > 0
                    || actual == Completeness.COMPLETE
                    && coverage.nominalResidual().abs().compareTo(coverage.closureTolerance()) > 0) {
                errors.add("WEIGHT_SUM_OUTSIDE_TOLERANCE");
            }
        }
        if (reference.basis() == WeightBasis.EXACT_FREE_FLOAT && actual == Completeness.COMPLETE) {
            if (members.stream().anyMatch(member -> !exactInputs(member.position()))) {
                errors.add("EXACT_BASIS_REQUIRES_COMPLETE_COMPONENTS");
                return errors;
            }
            var marketCap = members.stream().map(WeightMath::capitalization).reduce(ZERO, BigDecimal::add);
            if (marketCap.signum() <= 0 || members.stream().anyMatch(member ->
                    member.position().fraction().multiply(marketCap).subtract(capitalization(member))
                            .abs().compareTo(tolerance.multiply(marketCap)) > 0)) {
                errors.add("FRACTION_DISAGREES_WITH_CAPITALIZATION");
            }
        }
        return errors;
    }

    private static List<BigDecimal> fractions(List<Member> members) {
        return members.stream().filter(Objects::nonNull).map(Member::position).filter(Objects::nonNull)
                .map(Position::fraction).filter(Objects::nonNull).toList();
    }

    private static BigDecimal rounding(WeightReference reference, int count) {
        return reference.basis() == WeightBasis.ROUNDED_PUBLISHED
                ? HALF.movePointLeft(reference.precision()).multiply(BigDecimal.valueOf(count)) : ZERO;
    }

    private static boolean exactInputs(Position position) {
        return position != null && position.sharesOutstanding() != null && position.investibleWeightFactor() != null
                && position.adjustedShares() != null && position.anchorPrice() != null;
    }

    private static BigDecimal capitalization(Member member) {
        return member.position().adjustedShares().multiply(member.position().anchorPrice());
    }
}
