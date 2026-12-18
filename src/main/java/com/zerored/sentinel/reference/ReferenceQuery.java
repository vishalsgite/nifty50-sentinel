package com.zerored.sentinel.reference;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.zerored.sentinel.reference.ReferenceData.*;

public final class ReferenceQuery {
    private ReferenceQuery() {}

    public enum Status { AVAILABLE, PARTIAL, MISSING, STALE, CONFLICTING, UNSUPPORTED, UNQUALIFIED }
    public enum Qualification { QUALIFIED_AUTHORITATIVE, SYNTHETIC_FIXTURE, UNQUALIFIED }

    public record Cut(Scope scope, Instant effectiveAt, Instant knownBefore) {}

    public record Provenance(UUID editionId, long generation, UUID predecessorId, String sourceId,
                             String sourceVersion, String predecessorVersion, Change change, String authority,
                             String rightsVersion, String document, String sha256, Instant observedThrough,
                             Instant publishedThrough, Precision precision, Instant receivedAt, Instant knownAt,
                             Instant approvalExpiresAt) {
        public static Provenance of(ReferenceEdition edition) {
            var manifest = edition.manifest();
            return new Provenance(edition.id(), edition.generation(), edition.predecessorId(), manifest.sourceId(),
                    manifest.sourceVersion(), manifest.predecessorVersion(), manifest.change(), manifest.authority(),
                    manifest.rightsVersion(), manifest.document(), edition.sha256(), manifest.observedThrough(),
                    manifest.publishedThrough(), manifest.precision(), edition.receivedAt(), edition.knownAt(),
                    edition.approvedUntil());
        }
    }

    public record Membership(Instant effectiveFrom, Instant effectiveTo, int expectedCount, int observedCount,
                             String exceptionEvidence, CalendarReference calendar, Taxonomy taxonomy,
                             WeightStatus weights) {}

    public record Response<T>(int schemaVersion, String indexId, Cut cut, Status status, String reason,
                              Qualification qualification, Provenance provenance, Membership membership, T data) {}
    public record ListingMatch(UUID listingId, Member member) {}
    public record WeightStatus(Status status, String reason, WeightReference reference, WeightMath.Coverage coverage) {}
    public record WeightRow(UUID companyId, UUID securityId, UUID listingId, String sectorId, Position position) {}
    public record WeightView(WeightReference reference, WeightMath.Coverage coverage, List<WeightRow> weights) {}
    public record SectorView(Sector sector, List<Member> members) {}
}
