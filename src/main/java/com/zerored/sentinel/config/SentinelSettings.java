package com.zerored.sentinel.config;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import com.zerored.sentinel.reference.ReferenceData.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties("sentinel")
@Validated
public record SentinelSettings(
        @DefaultValue("sentinel") @Pattern(regexp = "[a-z][a-z0-9-]{0,47}") String installationId,
        @Valid @DefaultValue Storage storage,
        @Valid @DefaultValue Reference reference,
        @Valid @DefaultValue Imports imports,
        @Valid @DefaultValue Access access,
        @Valid @DefaultValue Provider provider,
        @Valid @DefaultValue Messaging messaging,
        @Valid @DefaultValue Bss bss) {

    public SentinelSettings {
        if (provider.liveEnabled() || messaging.enabled() || bss.enabled()) {
            throw new IllegalArgumentException("SNT-01 requires provider.live-enabled, messaging.enabled and bss.enabled to be false");
        }
        if (access.authoritativeReads() && (access.readBearer().isEmpty()
                || reference.sources().values().stream().noneMatch(s -> s.scope() == Scope.AUTHORITATIVE))) {
            throw new IllegalArgumentException("Authoritative reads require a read bearer and an approved authoritative source");
        }
    }

    public record Storage(
            @DefaultValue("sentinel") @Pattern(regexp = "(?=.{1,54}$)sentinel(?:_[a-z0-9]{1,42}){0,4}") String database,
            @DefaultValue("sentinel") @Pattern(regexp = "(?=.{1,54}$)sentinel(?:_[a-z0-9]{1,42}){0,4}") String schema) {}

    public record Reference(
            @DefaultValue("NIFTY_50") @Pattern(regexp = "[A-Z][A-Z0-9_]{0,39}") String indexId,
            @DefaultValue("50") @Min(1) @Max(250) int expectedMembers,
            @DefaultValue("NSE") @Pattern(regexp = "[A-Z][A-Z0-9_]{0,19}") String exchange,
            @DefaultValue("CASH") @Pattern(regexp = "[A-Z][A-Z0-9_]{0,19}") String segment,
            @DefaultValue("EQ") @Pattern(regexp = "[A-Z][A-Z0-9_]{0,19}") String series,
            @DefaultValue("KITE") @Pattern(regexp = "[A-Z][A-Z0-9_]{0,19}") String requiredProvider,
            @DefaultValue("Asia/Kolkata") ZoneId marketZone,
            @DefaultValue("180d") Duration maximumReferenceAge,
            @DefaultValue("7d") Duration maximumWeightAge,
            @DefaultValue("0.00000001") BigDecimal exactWeightTolerance,
            @DefaultValue("4") @Min(1) @Max(18) int minimumRoundedPrecision,
            Map<@Pattern(regexp = "[a-z][a-z0-9-]{0,47}") String, @Valid Source> sources) {

        public Reference {
            sources = sources == null ? Map.of() : Map.copyOf(sources);
            if (sources.values().stream().map(Source::scope).distinct().count() != sources.size()) {
                throw new IllegalArgumentException("Configure at most one source for each reference scope");
            }
            if (maximumReferenceAge.isNegative() || maximumReferenceAge.isZero()
                    || maximumWeightAge.isNegative() || maximumWeightAge.isZero()
                    || maximumReferenceAge.compareTo(Duration.ofDays(3650)) > 0
                    || maximumWeightAge.compareTo(Duration.ofDays(3650)) > 0) {
                throw new IllegalArgumentException("Reference freshness ages must be positive and at most 3650 days");
            }
            if (exactWeightTolerance.signum() < 0 || exactWeightTolerance.scale() > 18
                    || exactWeightTolerance.compareTo(new BigDecimal("0.0001")) > 0) {
                throw new IllegalArgumentException("Exact weight tolerance must be a fraction between 0 and 0.0001 with scale at most 18");
            }
        }
    }

    public record Source(Scope scope, String authority, String rightsVersion, Instant expiresAt,
                         @DefaultValue("false") boolean allowExceptionalMembership,
                         Map<String, String> approvedArtifacts) {
        public Source {
            approvedArtifacts = approvedArtifacts == null ? Map.of() : Map.copyOf(approvedArtifacts);
            if (scope == null || !label(authority) || !label(rightsVersion)) {
                throw new IllegalArgumentException("Reference sources require scope, authority and rights-version");
            }
            if (scope == Scope.AUTHORITATIVE && (expiresAt == null || approvedArtifacts.isEmpty())) {
                throw new IllegalArgumentException("Authoritative reference sources require expiry and approved version-to-SHA-256 mappings");
            }
            if (expiresAt != null && expiresAt.getNano() % 1000 != 0) {
                throw new IllegalArgumentException("Source expiry must have microsecond or coarser precision");
            }
            if (approvedArtifacts.entrySet().stream().anyMatch(e -> !label(e.getKey())
                    || !e.getValue().matches("[a-f0-9]{64}"))) {
                throw new IllegalArgumentException("Approved reference artifacts require version identifiers and lowercase SHA-256");
            }
        }
    }

    public record Imports(
            @DefaultValue("var/reference-import") Path root,
            @DefaultValue("") String file,
            @DefaultValue("") String sha256,
            @DefaultValue("4194304") @Min(1024) @Max(16777216) int maximumBytes,
            @DefaultValue("24") @Min(1) @Max(96) int maximumSlices,
            @DefaultValue("512") @Min(1) @Max(2048) int maximumActions,
            @DefaultValue("60s") Duration transactionTimeout) {
        public Imports {
            if (transactionTimeout.compareTo(Duration.ofSeconds(1)) < 0
                    || transactionTimeout.compareTo(Duration.ofMinutes(5)) > 0
                    || transactionTimeout.getNano() != 0) {
                throw new IllegalArgumentException("Import transaction timeout must be whole seconds from 1 to 300");
            }
        }
    }

    public record Access(@DefaultValue("") String readBearer, @DefaultValue("false") boolean authoritativeReads) {
        public Access {
            if (!readBearer.isEmpty() && !readBearer.matches("[A-Za-z0-9_-]{32,160}")) {
                throw new IllegalArgumentException("Reference read bearer must contain 32 to 160 URL-safe characters");
            }
        }

        @Override
        public String toString() {
            return "Access[authoritativeReads=" + authoritativeReads + "]";
        }
    }

    public record Provider(@DefaultValue("false") boolean liveEnabled) {}

    public record Messaging(@DefaultValue("false") boolean enabled,
                            @DefaultValue("sentinel.reference") @Pattern(regexp = "sentinel[.][a-z0-9._-]{1,80}") String topicPrefix,
                            @DefaultValue("sentinel-reference") @Pattern(regexp = "sentinel-[a-z0-9-]{1,70}") String consumerGroup) {}

    public record Bss(@DefaultValue("false") boolean enabled, URI baseUrl,
                      @DefaultValue("sentinel") @Pattern(regexp = "[a-z][a-z0-9-]{0,47}") String consumerId) {
        public Bss {
            if (baseUrl != null && (!"https".equals(baseUrl.getScheme()) || baseUrl.getHost() == null
                    || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null)) {
                throw new IllegalArgumentException("BSS base URL must be an HTTPS service URL without credentials, query or fragment");
            }
        }
    }

    private static boolean label(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9:._/-]{0,119}");
    }
}
