package com.zerored.sentinel.reference;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Version 1 import vocabulary. Effective windows apply to a coherent set of reference facts. */
public final class ReferenceData {
    public static final int SCHEMA_VERSION = 1;

    private ReferenceData() {}

    public enum Scope { AUTHORITATIVE, SYNTHETIC }
    public enum Change { ORIGINAL, UPDATE, CORRECTION }
    public enum Precision { SECOND, MILLISECOND, MICROSECOND }
    public enum ListingStatus { ACTIVE, SUSPENDED }
    public enum WeightBasis { EXACT_FREE_FLOAT, ROUNDED_PUBLISHED, UNAVAILABLE }
    public enum Completeness { COMPLETE, PARTIAL, MISSING }

    public enum ActionKind {
        SPLIT, BONUS, DIVIDEND, RIGHTS, BUYBACK, MERGER, DEMERGER, SYMBOL_CHANGE,
        SECURITY_REPLACEMENT, INDEX_ADDITION, INDEX_REMOVAL, ADJUSTED_SHARES_CHANGE, FREE_FLOAT_CHANGE
    }

    public enum ActionStatus { ANNOUNCED, CONFIRMED, EFFECTIVE, WITHDRAWN }

    public record Artifact(int schemaVersion, Manifest manifest, List<Slice> slices, List<CorporateAction> actions) {}

    public record Manifest(String indexId, Scope scope, String sourceId, String sourceVersion,
                           String predecessorVersion, Change change, String document, String authority,
                           String rightsVersion, Instant observedThrough, Instant publishedThrough, Precision precision) {}

    /** Each slice has an exclusive, optional end. A narrower fact window is represented by splitting a slice. */
    public record Slice(Instant effectiveFrom, Instant effectiveTo, String exceptionEvidence,
                        CalendarReference calendar, Taxonomy taxonomy, WeightReference weights, List<Member> members) {}

    public record CalendarReference(String id, String version, String zone, String evidence) {}

    public record Taxonomy(String id, String version, String evidence, List<Sector> sectors) {}
    public record Sector(String id, String name, List<Industry> industries) {}
    public record Industry(String id, String name) {}

    public record Member(UUID companyId, String companyName, UUID issuerId, String issuerName,
                         UUID securityId, String isin, String sectorId, String industryId,
                         Listing primaryListing, List<Listing> alternateListings, Position position) {}

    public record Listing(UUID id, String exchange, String segment, String series, String symbol,
                          ListingStatus status, List<String> aliases, List<Mapping> mappings) {}
    public record Mapping(String provider, String token, String evidence) {}

    public record WeightReference(WeightBasis basis, Completeness completeness, String unit, Integer precision,
                                  Instant observedThrough, Instant publishedThrough, String priceBasis,
                                  BigDecimal divisor, String evidence) {}

    public record Position(BigDecimal fraction, BigDecimal sharesOutstanding, BigDecimal investibleWeightFactor,
                           BigDecimal adjustedShares, BigDecimal anchorPrice) {}

    public record CorporateAction(UUID id, int revision, Integer predecessorRevision, ActionKind kind,
                                  ActionStatus status, UUID issuerId, UUID securityId, Instant announcedThrough,
                                  Instant publishedThrough, Instant effectiveAt, LocalDate exDate, LocalDate recordDate,
                                  String evidence, ActionTerms terms) {}

    /** Terms are supplied facts. There is no inferred adjustment or application to prices. */
    public record ActionTerms(BigDecimal newShares, BigDecimal oldShares, BigDecimal cashPerShare,
                              String currency, BigDecimal subscriptionPrice, UUID successorSecurityId,
                              String previousSymbol, String newSymbol, BigDecimal adjustedShares,
                              BigDecimal investibleWeightFactor) {}
}
