package com.zerored.sentinel.market;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceData.CalendarReference;
import com.zerored.sentinel.reference.ReferenceData.ListingStatus;
import com.zerored.sentinel.reference.ReferenceData.Member;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceQuery.Qualification;
import com.zerored.sentinel.reference.ReferenceQuery.Response;
import com.zerored.sentinel.reference.ReferenceQuery.Status;

import static com.zerored.sentinel.market.MarketData.Binding;

public record MarketRoster(String indexId, Scope scope, UUID edition, String sha256, String source,
                           Instant effectiveFrom, Instant validUntil, CalendarReference calendar,
                           Map<Long, Binding> authorized, int expected, int members, int suspended, int missing,
                           boolean weightQualified, String reason) {

    public MarketRoster { authorized = Map.copyOf(authorized); }

    public static MarketRoster resolve(Response<List<Member>> view, SentinelSettings.Reference rules) {
        Scope scope = view.cut().scope();
        Qualification required = scope == Scope.AUTHORITATIVE ? Qualification.QUALIFIED_AUTHORITATIVE
                : Qualification.SYNTHETIC_FIXTURE;
        if (view.status() != Status.AVAILABLE || view.qualification() != required || view.membership() == null
                || view.provenance() == null || view.data() == null || !rules.indexId().equals(view.indexId())) {
            return unavailable(rules, scope, view.status().name());
        }

        var membership = view.membership();
        var provenance = view.provenance();
        if (membership.observedCount() != rules.expectedMembers() || view.data().size() != rules.expectedMembers()) {
            return unavailable(rules, scope, "MEMBERSHIP_COUNT");
        }
        boolean weights = membership.weights() != null && membership.weights().status() == Status.AVAILABLE;
        int suspended = 0, missing = 0;
        var slots = new HashMap<Long, Binding>();
        for (var member : view.data()) {
            var listing = member.primaryListing();
            if (listing.status() == ListingStatus.SUSPENDED) {
                suspended++;
                continue;
            }
            List<String> tokens = listing.mappings().stream()
                    .filter(m -> rules.requiredProvider().equals(m.provider())).map(m -> m.token()).toList();
            Long token = tokens.size() == 1 ? token(tokens.getFirst()) : null;
            if (token == null || !rules.exchange().equals(listing.exchange())
                    || !rules.segment().equals(listing.segment()) || !rules.series().equals(listing.series())) {
                missing++;
                continue;
            }
            var weight = weights && member.position() != null ? member.position().fraction() : null;
            var binding = new Binding(token, member.companyId(), member.issuerId(), member.securityId(), listing.id(),
                    member.isin(), listing.symbol(), member.sectorId(), weight);
            if (slots.putIfAbsent(token, binding) != null) return unavailable(rules, scope, "AMBIGUOUS_TOKEN");
        }
        if (missing != 0) slots.clear();
        Instant until = earlier(membership.effectiveTo(), provenance.approvalExpiresAt());
        until = earlier(until, provenance.publishedThrough().plus(rules.maximumReferenceAge()));
        return new MarketRoster(view.indexId(), scope, provenance.editionId(), provenance.sha256(), provenance.sourceId(),
                membership.effectiveFrom(), until, membership.calendar(), slots, rules.expectedMembers(), view.data().size(),
                suspended, missing, weights, missing == 0 ? null : "MAPPING_MISSING");
    }

    public static MarketRoster unavailable(SentinelSettings.Reference rules, Scope scope, String reason) {
        return new MarketRoster(rules.indexId(), scope, null, null, null, null, Instant.EPOCH, null,
                Map.of(), rules.expectedMembers(), 0, 0, rules.expectedMembers(), false, reason);
    }

    public boolean validAt(Instant now) {
        return reason == null && edition != null && !now.isBefore(effectiveFrom) && now.isBefore(validUntil)
                && !authorized.isEmpty();
    }

    public BigDecimal coveredWeight(java.util.Set<Long> seen) {
        if (!weightQualified || authorized.values().stream().anyMatch(b -> b.qualifiedWeight() == null)) return null;
        return authorized.values().stream().filter(b -> seen.contains(b.token())).map(Binding::qualifiedWeight)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static Instant earlier(Instant a, Instant b) {
        return a == null || b != null && b.isBefore(a) ? b : a;
    }

    private static Long token(String value) {
        if (!value.matches("[1-9][0-9]{0,9}")) return null;
        long token = Long.parseLong(value);
        return KiteCashDecoder.nseCash(token) ? token : null;
    }
}
