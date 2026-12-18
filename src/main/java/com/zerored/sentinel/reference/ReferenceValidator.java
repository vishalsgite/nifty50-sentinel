package com.zerored.sentinel.reference;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import org.springframework.stereotype.Component;

import static com.zerored.sentinel.reference.ReferenceData.*;
import static com.zerored.sentinel.reference.ReferenceFormat.*;

@Component
public class ReferenceValidator {
    public record Issue(String record, String code) {}
    public record Report(int submittedRecords, int rejectedRecords, int issueCount, List<Issue> issues) {
        public boolean valid() {
            return issueCount == 0;
        }
    }

    private final SentinelSettings settings;
    private final ReferencePolicy policy;

    public ReferenceValidator(SentinelSettings settings, ReferencePolicy policy) {
        this.settings = settings;
        this.policy = policy;
    }

    public Report validate(Artifact artifact, String digest, Instant received) {
        var problems = new Problems();
        if (artifact == null || artifact.schemaVersion() != SCHEMA_VERSION) {
            problems.add("artifact", "UNSUPPORTED_SCHEMA");
            return problems.report(0);
        }
        var manifest = artifact.manifest();
        if (!manifestFormat(manifest, received)) problems.add("manifest", "INVALID_MANIFEST");
        if (!policy.allows(manifest, digest, received)) problems.add("manifest", "SOURCE_UNAPPROVED");
        if (artifact.slices() == null || artifact.slices().isEmpty()
                || artifact.slices().size() > settings.imports().maximumSlices()
                || artifact.actions() == null || artifact.actions().size() > settings.imports().maximumActions()) {
            problems.add("artifact", "REFERENCE_LIMIT_OR_MISSING_COLLECTION");
            return problems.report(0);
        }
        int records = artifact.actions().size() + artifact.slices().stream().filter(Objects::nonNull)
                .map(Slice::members).filter(Objects::nonNull).mapToInt(List::size).sum();
        if (!problems.empty()) return problems.report(records);

        Instant previousEnd = null;
        var identities = new HashMap<IdentityKey, String>();
        for (int i = 0; i < artifact.slices().size(); i++) {
            var slice = artifact.slices().get(i);
            String key = "slices[" + i + "]";
            if (slice == null || !instant(slice.effectiveFrom())
                    || slice.effectiveTo() != null && (!instant(slice.effectiveTo())
                    || !slice.effectiveFrom().isBefore(slice.effectiveTo()))) {
                problems.add(key, "INVALID_EFFECTIVE_INTERVAL");
                continue;
            }
            if (i > 0 && (previousEnd == null || slice.effectiveFrom().isBefore(previousEnd))) {
                problems.add(key, "OVERLAPPING_OR_UNORDERED_INTERVAL");
            }
            previousEnd = slice.effectiveTo();
            validateSlice(manifest, slice, key, identities, problems);
        }
        validateActions(artifact.actions(), manifest, identities, problems);
        return problems.report(records);
    }

    private static boolean manifestFormat(Manifest manifest, Instant received) {
        return manifest != null && manifest.scope() != null && matches(manifest.sourceId(), LABEL)
                && matches(manifest.sourceVersion(), LABEL) && matches(manifest.authority(), LABEL)
                && matches(manifest.rightsVersion(), LABEL) && matches(manifest.document(), LABEL)
                && manifest.change() != null
                && (manifest.change() == Change.ORIGINAL && manifest.predecessorVersion() == null
                    || manifest.change() != Change.ORIGINAL && matches(manifest.predecessorVersion(), LABEL)
                        && !manifest.sourceVersion().equals(manifest.predecessorVersion()))
                && upperBound(manifest.observedThrough(), manifest.precision())
                && upperBound(manifest.publishedThrough(), manifest.precision())
                && !manifest.observedThrough().isAfter(manifest.publishedThrough())
                && !manifest.publishedThrough().isAfter(received);
    }

    private static boolean upperBound(Instant value, Precision precision) {
        if (!instant(value) || precision == null) return false;
        return switch (precision) {
            case MICROSECOND -> true;
            case MILLISECOND -> value.getNano() % 1_000_000 == 999_000;
            case SECOND -> value.getNano() == 999_999_000;
        };
    }

    private void validateSlice(Manifest manifest, Slice slice, String key, Map<IdentityKey, String> identities,
                               Problems problems) {
        int originalIssues = problems.count;
        if (slice.members() == null || slice.members().isEmpty() || slice.members().size() > 250) {
            problems.add(key, "INVALID_MEMBERSHIP_COUNT");
            return;
        }
        boolean exceptional = slice.members().size() != settings.reference().expectedMembers();
        if (exceptional ? !matches(slice.exceptionEvidence(), LABEL) || !policy.allowsException(manifest.sourceId())
                : slice.exceptionEvidence() != null) {
            problems.add(key, "UNEXPECTED_MEMBERSHIP_COUNT_OR_EXCEPTION");
        }
        var cal = slice.calendar();
        if (cal == null || !matches(cal.id(), LABEL) || !matches(cal.version(), LABEL)
                || !settings.reference().marketZone().getId().equals(cal.zone()) || !matches(cal.evidence(), LABEL)) {
            problems.add(key, "UNQUALIFIED_CALENDAR_REFERENCE");
        }
        var taxonomy = sectors(slice.taxonomy(), key, problems);
        var companies = new HashSet<UUID>();
        var issuers = new HashSet<UUID>();
        var securities = new HashSet<UUID>();
        var isins = new HashSet<String>();
        var listings = new HashSet<UUID>();
        var symbols = new HashSet<String>();
        var tokens = new HashSet<String>();
        for (int i = 0; i < slice.members().size(); i++) {
            var member = slice.members().get(i);
            String row = key + ".members[" + i + "]";
            if (member == null || member.companyId() == null || member.issuerId() == null || member.securityId() == null
                    || !displayName(member.companyName()) || !displayName(member.issuerName())
                    || !isin(member.isin(), manifest.scope())) {
                problems.add(row, "INVALID_COMPANY_ISSUER_OR_SECURITY");
                continue;
            }
            if (!companies.add(member.companyId()) | !issuers.add(member.issuerId())
                    | !securities.add(member.securityId()) | !isins.add(member.isin())) {
                problems.add(row, "DUPLICATE_CONSTITUENT_IDENTITY");
            }
            if (member.industryId() == null || !taxonomy.getOrDefault(member.sectorId(), Set.of()).contains(member.industryId())) {
                problems.add(row, "UNKNOWN_SECTOR_OR_INDUSTRY");
            }
            for (var binding : memberBindings(member).entrySet()) {
                String previous = identities.putIfAbsent(binding.getKey(), binding.getValue());
                if (previous != null && !previous.equals(binding.getValue())) {
                    problems.add(row, "CANONICAL_BINDING_CHANGED");
                }
            }

            var primary = member.primaryListing();
            if (primary == null || !settings.reference().exchange().equals(primary.exchange())
                    || !settings.reference().segment().equals(primary.segment())
                    || !settings.reference().series().equals(primary.series())) {
                problems.add(row, "PRIMARY_LISTING_OUT_OF_SCOPE");
            }
            validateListing(primary, row, listings, symbols, tokens, problems);
            if (primary != null && primary.status() == ListingStatus.ACTIVE && primary.mappings() != null
                    && primary.mappings().stream().filter(Objects::nonNull)
                    .noneMatch(mapping -> settings.reference().requiredProvider().equals(mapping.provider()))) {
                problems.add(row, "REQUIRED_PROVIDER_MAPPING_MISSING");
            }
            if (member.alternateListings() == null || member.alternateListings().size() > 4) {
                problems.add(row, "INVALID_ALTERNATE_LISTINGS");
            } else {
                member.alternateListings().forEach(l -> validateListing(l, row, listings, symbols, tokens, problems));
            }
            validatePosition(member.position(), row, problems);
        }

        var weight = slice.weights();
        if (weight == null || weight.basis() == null) {
            problems.add(key + ".weights", "WEIGHT_REFERENCE_REQUIRED");
        } else if (weight.basis() != WeightBasis.UNAVAILABLE
                && (!upperBound(weight.observedThrough(), manifest.precision())
                    || !upperBound(weight.publishedThrough(), manifest.precision())
                    || weight.observedThrough().isAfter(slice.effectiveFrom())
                    || weight.publishedThrough().isBefore(weight.observedThrough())
                    || weight.publishedThrough().isAfter(manifest.publishedThrough())
                    || !matches(weight.evidence(), LABEL) || !matches(weight.priceBasis(), LABEL)
                    || !positive(weight.divisor()))) {
            problems.add(key + ".weights", "UNQUALIFIED_WEIGHT_CLOCK_OR_BASIS");
        } else if (weight.basis() == WeightBasis.UNAVAILABLE && (weight.unit() != null || weight.observedThrough() != null
                || weight.publishedThrough() != null || weight.priceBasis() != null || weight.evidence() != null)) {
            problems.add(key + ".weights", "UNAVAILABLE_WEIGHT_HAS_VALUES");
        }
        if (problems.count == originalIssues) {
            WeightMath.validate(weight, slice.members(), settings.reference().exactWeightTolerance(),
                    settings.reference().minimumRoundedPrecision()).forEach(code -> problems.add(key + ".weights", code));
        }
    }

    private static Map<String, Set<String>> sectors(Taxonomy taxonomy, String key, Problems problems) {
        var result = new HashMap<String, Set<String>>();
        if (taxonomy == null || !matches(taxonomy.id(), LABEL) || !matches(taxonomy.version(), LABEL)
                || !matches(taxonomy.evidence(), LABEL) || taxonomy.sectors() == null
                || taxonomy.sectors().isEmpty() || taxonomy.sectors().size() > 80) {
            problems.add(key + ".taxonomy", "UNQUALIFIED_TAXONOMY");
            return result;
        }
        for (var sector : taxonomy.sectors()) {
            if (sector == null || !matches(sector.id(), LABEL) || !displayName(sector.name())
                    || sector.industries() == null || sector.industries().isEmpty() || sector.industries().size() > 80) {
                problems.add(key + ".taxonomy", "INVALID_SECTOR");
                continue;
            }
            var industries = new HashSet<String>();
            for (var industry : sector.industries()) {
                if (industry == null || !matches(industry.id(), LABEL) || !displayName(industry.name())
                        || !industries.add(industry.id())) {
                    problems.add(key + ".taxonomy", "INVALID_OR_DUPLICATE_INDUSTRY");
                }
            }
            if (result.putIfAbsent(sector.id(), industries) != null) {
                problems.add(key + ".taxonomy", "DUPLICATE_SECTOR");
            }
        }
        return result;
    }

    private static void validateListing(Listing listing, String row, Set<UUID> ids, Set<String> symbols,
                                        Set<String> tokens, Problems problems) {
        if (listing == null || listing.id() == null || !matches(listing.exchange(), CODE)
                || !matches(listing.segment(), CODE) || !matches(listing.series(), CODE)
                || !matches(listing.symbol(), SYMBOL) || listing.status() == null
                || listing.aliases() == null || listing.aliases().size() > 16
                || listing.mappings() == null || listing.mappings().size() > 8) {
            problems.add(row, "INVALID_LISTING");
            return;
        }
        String venue = listing.exchange() + "/" + listing.segment() + "/" + listing.series() + "/";
        if (!ids.add(listing.id()) || !symbols.add(venue + listing.symbol())) problems.add(row, "DUPLICATE_LISTING");
        for (String alias : listing.aliases()) {
            if (!matches(alias, SYMBOL) || !symbols.add(venue + alias)) problems.add(row, "AMBIGUOUS_SYMBOL_ALIAS");
        }
        var providers = new HashSet<String>();
        for (var mapping : listing.mappings()) {
            if (mapping == null || !matches(mapping.provider(), CODE) || !matches(mapping.token(), TOKEN)
                    || !matches(mapping.evidence(), LABEL) || !providers.add(mapping.provider())
                    || !tokens.add(mapping.provider() + "/" + mapping.token())) {
                problems.add(row, "INVALID_OR_AMBIGUOUS_PROVIDER_MAPPING");
            }
        }
    }

    private static void validatePosition(Position position, String row, Problems problems) {
        if (position == null) return;
        var shares = position.sharesOutstanding();
        if (!fraction(position.fraction()) || !positive(shares) || shares != null && shares.stripTrailingZeros().scale() > 0
                || !fraction(position.investibleWeightFactor()) || !nonnegative(position.adjustedShares())
                || !positive(position.anchorPrice())) {
            problems.add(row, "INVALID_WEIGHT_OR_FLOAT");
        } else if (shares != null && position.investibleWeightFactor() != null && position.adjustedShares() != null
                && shares.multiply(position.investibleWeightFactor()).compareTo(position.adjustedShares()) != 0) {
            problems.add(row, "ADJUSTED_SHARES_MISMATCH");
        }
    }

    private static void validateActions(List<CorporateAction> actions, Manifest manifest,
                                        Map<IdentityKey, String> identities, Problems problems) {
        var groups = new java.util.LinkedHashMap<UUID, List<CorporateAction>>();
        for (int i = 0; i < actions.size(); i++) {
            var action = actions.get(i);
            String row = "actions[" + i + "]";
            if (action == null || action.id() == null || action.kind() == null || action.status() == null
                    || action.revision() < 1 || action.issuerId() == null || action.securityId() == null
                    || !identities.getOrDefault(new IdentityKey("SECURITY", action.securityId().toString()), "")
                    .startsWith(action.issuerId() + "/")
                    || !upperBound(action.announcedThrough(), manifest.precision())
                    || !upperBound(action.publishedThrough(), manifest.precision())
                    || action.announcedThrough().isAfter(action.publishedThrough())
                    || action.publishedThrough().isAfter(manifest.publishedThrough())
                    || action.effectiveAt() != null && !instant(action.effectiveAt())
                    || action.status() == ActionStatus.EFFECTIVE && (action.effectiveAt() == null
                        || action.effectiveAt().isAfter(action.publishedThrough()))
                    || !matches(action.evidence(), LABEL) || !validTerms(action.terms())) {
                problems.add(row, "INVALID_CORPORATE_ACTION");
                continue;
            }
            groups.computeIfAbsent(action.id(), ignored -> new ArrayList<>()).add(action);
        }
        for (var group : groups.values()) {
            group.sort(Comparator.comparingInt(CorporateAction::revision));
            CorporateAction prior = null;
            for (var action : group) {
                if (prior == null ? action.revision() != 1 || action.predecessorRevision() != null
                        : action.revision() != prior.revision() + 1
                        || !Objects.equals(action.predecessorRevision(), prior.revision())
                        || action.kind() != prior.kind() || !action.issuerId().equals(prior.issuerId())
                        || !action.securityId().equals(prior.securityId())
                        || action.publishedThrough().isBefore(prior.publishedThrough())) {
                    problems.add("actionLineage", "INCONSISTENT_ACTION_CHAIN");
                    break;
                }
                prior = action;
            }
        }
    }

    private static boolean validTerms(ActionTerms t) {
        return t == null || (t.newShares() == null) == (t.oldShares() == null)
                && positive(t.newShares()) && positive(t.oldShares()) && nonnegative(t.cashPerShare())
                && positive(t.subscriptionPrice()) && nonnegative(t.adjustedShares()) && fraction(t.investibleWeightFactor())
                && (t.currency() == null || matches(t.currency(), "[A-Z]{3}"))
                && ((t.cashPerShare() == null && t.subscriptionPrice() == null) || t.currency() != null)
                && (t.previousSymbol() == null || matches(t.previousSymbol(), SYMBOL))
                && (t.newSymbol() == null || matches(t.newSymbol(), SYMBOL));
    }

    public record IdentityKey(String kind, String id) {}

    public static Map<IdentityKey, String> memberBindings(Member member) {
        var result = new HashMap<IdentityKey, String>();
        result.put(new IdentityKey("COMPANY", member.companyId().toString()), member.issuerId().toString());
        result.put(new IdentityKey("SECURITY", member.securityId().toString()), member.issuerId() + "/" + member.isin());
        result.put(new IdentityKey("ISIN", member.isin()), member.securityId().toString());
        bindListing(result, member, member.primaryListing());
        if (member.alternateListings() != null) {
            member.alternateListings().forEach(listing -> bindListing(result, member, listing));
        }
        return result;
    }

    private static void bindListing(Map<IdentityKey, String> result, Member member, Listing listing) {
        if (listing == null || listing.id() == null) return;
        result.put(new IdentityKey("LISTING", listing.id().toString()),
                member.securityId() + "/" + listing.exchange() + "/" + listing.segment() + "/" + listing.series());
    }

    private static boolean positive(BigDecimal d) {
        return numeric(d) && (d == null || d.signum() > 0);
    }

    private static boolean nonnegative(BigDecimal d) {
        return numeric(d) && (d == null || d.signum() >= 0);
    }

    private static boolean fraction(BigDecimal d) {
        return nonnegative(d) && (d == null || d.compareTo(BigDecimal.ONE) <= 0);
    }

    private static boolean displayName(String name) {
        return name != null && !name.isBlank() && name.length() <= 160 && name.chars().noneMatch(Character::isISOControl);
    }

    private static class Problems {
        private static final int MAX_REPORTED = 100;
        private final List<Issue> details = new ArrayList<>();
        private int count;

        boolean empty() {
            return count == 0;
        }

        void add(String row, String code) {
            count++;
            if (details.size() < MAX_REPORTED) details.add(new Issue(row, code));
        }

        Report report(int records) {
            return new Report(records, count == 0 ? 0 : records, count, List.copyOf(details));
        }
    }
}
