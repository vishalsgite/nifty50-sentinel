package com.zerored.sentinel.reference;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Map;
import java.util.function.Consumer;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.config.SentinelSettings.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.reference.FixtureArtifacts.*;
import static com.zerored.sentinel.reference.ReferenceData.Scope;
import static org.assertj.core.api.Assertions.*;

class ReferenceValidatorTest {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.00000001");
    private static final String DIGEST = "a".repeat(64);
    private final ReferenceValidator validator = validator(false, null);

    private static ReferenceValidator validator(boolean allowException, Source authority) {
        var sources = new java.util.HashMap<>(Map.of("demo-fixture",
                new Source(Scope.SYNTHETIC, "SENTINEL_TEST", "local-fixture-v1", null, allowException, Map.of())));
        if (authority != null) sources.put("approved", authority);
        var settings = new SentinelSettings("sentinel-test", new Storage("sentinel", "sentinel_test"),
                new Reference("NIFTY_50", 50, "NSE", "CASH", "EQ", "KITE", ZoneId.of("Asia/Kolkata"),
                        Duration.ofDays(180), Duration.ofDays(7), TOLERANCE, 4, sources),
                new Imports(Path.of("fixtures/reference"), "", "", 4_194_304, 24, 512, Duration.ofSeconds(60)),
                new Access("", false), new Provider(false), new Messaging(false, "sentinel.reference", "sentinel-reference"),
                new Bss(false, null, "sentinel"));
        return new ReferenceValidator(settings, new ReferencePolicy(settings));
    }

    @Test
    void authenticatedFixtureBytesAndAllFiftyIdentitiesReconcile() throws Exception {
        assertThat(digest(originalBytes())).isEqualTo(FIXTURE_SHA256);
        var file = toArtifact(original());
        var result = validator.validate(file, DIGEST, RECEIPT);
        assertThat(result.issues()).isEmpty();
        assertThat(result.submittedRecords()).isEqualTo(51);
        var slice = file.slices().getFirst();
        assertThat(slice.members()).hasSize(50);
        assertThat(slice.members().stream().map(ReferenceData.Member::isin).distinct()).hasSize(50);
        assertThat(slice.members().getFirst().alternateListings()).hasSize(1);
        var coverage = WeightMath.coverage(slice.weights(), slice.members(), TOLERANCE);
        assertThat(coverage.reportedSum()).isEqualByComparingTo("1.00");
        assertThat(coverage.uncoveredWeight()).isEqualByComparingTo("0");
        assertThat(slice.weights().divisor()).isEqualByComparingTo("2000");
        assertThat(slice.members().get(0).position().adjustedShares()).isEqualByComparingTo("500");
        assertThat(slice.members().get(49).position().fraction()).isEqualByComparingTo("0.03");
    }

    @ParameterizedTest
    @ValueSource(strings = {"companyId", "issuerId", "securityId", "isin"})
    void rejectsDuplicateCanonicalConstituents(String field) throws Exception {
        invalid("DUPLICATE_CONSTITUENT_IDENTITY",
                data -> member(slice(data), 1).set(field, member(slice(data), 0).get(field)));
    }

    @Test
    void rejectsMissingConstituentWithoutExceptionEvidence() throws Exception {
        invalid("UNEXPECTED_MEMBERSHIP_COUNT_OR_EXCEPTION", data -> array(slice(data), "members").remove(0));
    }

    @Test
    void explicitlyApprovedExceptionalRosterRetainsItsCount() throws Exception {
        var data = original();
        var slice = slice(data);
        array(slice, "members").remove(49);
        slice.put("exceptionEvidence", "fixture-special-cohort");
        removeWeights(slice);
        assertThat(validator(true, null).validate(toArtifact(data), DIGEST, RECEIPT).issues()).isEmpty();
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).valid()).isFalse();
    }

    @Test
    void missingOrUnknownSectorIsRejectedWithoutInventingAClassification() throws Exception {
        invalid("UNKNOWN_SECTOR_OR_INDUSTRY", data -> member(slice(data), 0).remove("industryId"));
        invalid("UNKNOWN_SECTOR_OR_INDUSTRY", data -> member(slice(data), 0).put("sectorId", "absent-sector"));
    }

    @Test
    void duplicateBrokerTokenAndSymbolAliasesAreRejected() throws Exception {
        invalid("INVALID_OR_AMBIGUOUS_PROVIDER_MAPPING", data -> {
            var mapping = (ObjectNode) array(primary(member(slice(data), 1)), "mappings").get(0);
            mapping.put("token", "FIXTURE-0001");
        });
        invalid("AMBIGUOUS_SYMBOL_ALIAS", data -> array(primary(member(slice(data), 1)), "aliases").add("SNTFIX01"));
        invalid("REQUIRED_PROVIDER_MAPPING_MISSING", data -> array(primary(member(slice(data), 0)), "mappings").removeAll());
    }

    @Test
    void rejectsBadIsinCheckDigitAndSyntheticRelabeling() throws Exception {
        invalid("INVALID_COMPANY_ISSUER_OR_SECURITY", data -> {
            var member = member(slice(data), 0);
            var isin = member.get("isin").asString();
            var alternate = isin.endsWith("0") ? "1" : "0";
            member.put("isin", isin.substring(0, 11) + alternate);
        });

        var data = original();
        object(data, "manifest").put("scope", "AUTHORITATIVE").put("sourceId", "approved")
                .put("authority", "TEST_APPROVAL").put("rightsVersion", "test-rights");
        var approval = new Source(Scope.AUTHORITATIVE, "TEST_APPROVAL", "test-rights",
                RECEIPT.plusSeconds(600), false, Map.of("fixture-v1", DIGEST));
        assertThat(validator(false, approval).validate(toArtifact(data), DIGEST, RECEIPT).issues())
                .extracting(ReferenceValidator.Issue::code).contains("INVALID_COMPANY_ISSUER_OR_SECURITY");
        assertThat(validator(false, approval).validate(toArtifact(data), "b".repeat(64), RECEIPT).issues())
                .extracting(ReferenceValidator.Issue::code).contains("SOURCE_UNAPPROVED");
        assertThat(validator(false, approval).validate(toArtifact(data), DIGEST, RECEIPT.plusSeconds(600)).issues())
                .extracting(ReferenceValidator.Issue::code).contains("SOURCE_UNAPPROVED");
    }

    @Test
    void validatesEachTemporalClockAndHalfOpenWindow() throws Exception {
        invalid("INVALID_EFFECTIVE_INTERVAL", data -> slice(data).put("effectiveTo", "2026-12-14T03:45:00Z"));
        invalid("INVALID_EFFECTIVE_INTERVAL", data -> slice(data).remove("effectiveFrom"));
        invalid("OVERLAPPING_OR_UNORDERED_INTERVAL", data -> array(data, "slices").add(slice(data).deepCopy()));
        invalid("INVALID_MANIFEST", data -> object(data, "manifest").put("publishedThrough", "2026-12-19T00:00:00Z"));
        invalid("INVALID_MANIFEST", data -> object(data, "manifest").put("publishedThrough", "2026-12-14T01:00:00.0000001Z"));
        invalid("UNQUALIFIED_WEIGHT_CLOCK_OR_BASIS",
                data -> object(slice(data), "weights").put("observedThrough", "2026-12-14T04:00:00Z"));
    }

    @Test
    void verifiesExactWeightsWithoutRoundingAndUnqualifiedMissingWeights() throws Exception {
        invalid("INVALID_WEIGHT_OR_FLOAT", data -> position(member(slice(data), 0)).put("fraction", -0.01));
        invalid("INVALID_WEIGHT_OR_FLOAT", data -> position(member(slice(data), 0)).put("fraction", 2));
        invalid("WEIGHTS_REQUIRE_DECIMAL_FRACTIONS", data -> object(slice(data), "weights").put("unit", "PERCENT"));
        invalid("WEIGHT_COVERAGE_MISMATCH", data -> position(member(slice(data), 0)).remove("fraction"));
        invalid("WEIGHT_SUM_OUTSIDE_TOLERANCE", data -> position(member(slice(data), 0)).put("fraction", 0.02));
        invalid("FRACTION_DISAGREES_WITH_CAPITALIZATION", data -> {
            position(member(slice(data),0)).put("fraction", 0.011);
            position(member(slice(data),1)).put("fraction", 0.009);
        });
        invalid("ADJUSTED_SHARES_MISMATCH", data -> position(member(slice(data),0)).put("adjustedShares", 501));
        invalid("UNQUALIFIED_WEIGHT_CLOCK_OR_BASIS", data -> object(slice(data), "weights").put("divisor", 0));
    }

    @Test
    void roundedCoverageKeepsOriginalDenominatorAndProvesMissingWeightBounds() throws Exception {
        var data = original();
        var slice = slice(data);
        object(slice, "weights").put("basis", "ROUNDED_PUBLISHED").put("precision", 4).remove("divisor");
        position(member(slice,0)).put("fraction", 0.0099);
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).valid()).isTrue();
        var rounded = toArtifact(data).slices().getFirst();
        var complete = WeightMath.coverage(rounded.weights(), rounded.members(), TOLERANCE);
        assertThat(complete.reportedSum()).isEqualByComparingTo("0.9999");
        assertThat(complete.nominalResidual()).isEqualByComparingTo("0.0001");
        assertThat(complete.closureTolerance()).isEqualByComparingTo("0.00250");

        position(member(slice,0)).remove("fraction");
        object(slice, "weights").put("completeness", "PARTIAL");
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).valid()).isTrue();
        rounded = toArtifact(data).slices().getFirst();
        var partial = WeightMath.coverage(rounded.weights(), rounded.members(), TOLERANCE);
        assertThat(partial.reportedCount()).isEqualTo(49);
        assertThat(partial.reportedSum()).isEqualByComparingTo("0.99");
        assertThat(partial.uncoveredWeight()).isNull();
        assertThat(partial.uncoveredLower()).isEqualByComparingTo("0.00755");
        assertThat(partial.uncoveredUpper()).isEqualByComparingTo("0.01245");
        position(member(slice, 2)).put("fraction", 0.010001);
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).issues()).extracting(ReferenceValidator.Issue::code)
                .contains("WEIGHT_PRECISION_EXCEEDED");
    }

    @Test
    void noInventedWeightOrDivisorWhenAuthorityIsMissing() throws Exception {
        var data = original();
        removeWeights(slice(data));
        var slice = toArtifact(data).slices().getFirst();
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).valid()).isTrue();
        assertThat(slice.weights().divisor()).isNull();
        var coverage = WeightMath.coverage(slice.weights(), slice.members(), TOLERANCE);
        assertThat(coverage.reportedCount()).isZero();
        assertThat(coverage.missingCount()).isEqualTo(50);
        assertThat(coverage.reportedSum()).isNull();
        assertThat(coverage.uncoveredWeight()).isNull();
    }

    @Test
    void unknownDuplicateAndCoercedJsonValuesAreRejectedAtTheWire() throws Exception {
        String valid = JSON.writeValueAsString(original());
        assertThatThrownBy(() -> JSON.readValue(valid + " {}", ReferenceData.Artifact.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> JSON.readValue(valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"),
                ReferenceData.Artifact.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> JSON.readValue(valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"unknown\":true"),
                ReferenceData.Artifact.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> JSON.readValue(valid.replace("\"scope\":\"SYNTHETIC\"", "\"scope\":1"),
                ReferenceData.Artifact.class)).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> JSON.readValue(valid.replace("\"token\":\"FIXTURE-0001\"", "\"token\":1"),
                ReferenceData.Artifact.class)).isInstanceOf(JacksonException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SPLIT", "BONUS", "DIVIDEND", "RIGHTS", "BUYBACK", "MERGER", "DEMERGER", "SYMBOL_CHANGE",
            "SECURITY_REPLACEMENT", "INDEX_ADDITION", "INDEX_REMOVAL", "ADJUSTED_SHARES_CHANGE", "FREE_FLOAT_CHANGE"})
    void representsCorporateEventTypesWithoutInferringTerms(String kind) throws Exception {
        var data = original();
        var action = (ObjectNode) array(data, "actions").get(0);
        action.put("kind", kind).remove("terms");
        assertThat(validator.validate(toArtifact(data), DIGEST, RECEIPT).valid()).isTrue();
        assertThat(toArtifact(data).actions().getFirst().terms()).isNull();
    }

    @Test
    void corporateActionRevisionRequiresAnExplicitPredecessorAndCausalPublication() throws Exception {
        invalid("INCONSISTENT_ACTION_CHAIN", data -> ((ObjectNode) array(data,"actions").get(0)).put("revision",2));
        invalid("INVALID_CORPORATE_ACTION", data -> ((ObjectNode) array(data,"actions").get(0))
                .put("publishedThrough","2026-12-13T09:00:00Z"));
    }

    private void invalid(String code, Consumer<ObjectNode> mutation) throws Exception {
        var data = original();
        mutation.accept(data);
        var report = validator.validate(toArtifact(data), DIGEST, RECEIPT);
        assertThat(report.valid()).isFalse();
        assertThat(report.rejectedRecords()).isPositive();
        assertThat(report.issues()).extracting(ReferenceValidator.Issue::code).contains(code);
    }

    private static void removeWeights(ObjectNode slice) {
        slice.putObject("weights").put("basis", "UNAVAILABLE").put("completeness", "MISSING");
        array(slice, "members").forEach(node -> ((ObjectNode) node).remove("position"));
    }
}
