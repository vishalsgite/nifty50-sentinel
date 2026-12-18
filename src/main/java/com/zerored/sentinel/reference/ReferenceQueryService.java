package com.zerored.sentinel.reference;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.store.ReferenceReadStore;
import com.zerored.sentinel.reference.store.ReferenceReadStore.Identity;
import com.zerored.sentinel.reference.store.ReferenceReadStore.SliceRow;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;

import static com.zerored.sentinel.reference.ReferenceData.*;
import static com.zerored.sentinel.reference.ReferenceFormat.*;
import static com.zerored.sentinel.reference.ReferenceQuery.*;

@Service
public class ReferenceQueryService {
    private final ReferenceReadStore store;
    private final ReferencePolicy policy;
    private final SentinelSettings settings;
    private final Clock clock;
    private final MeterRegistry metrics;

    public ReferenceQueryService(ReferenceReadStore store, ReferencePolicy policy, SentinelSettings settings,
                                 Clock clock, MeterRegistry metrics) {
        this.store = store;
        this.policy = policy;
        this.settings = settings;
        this.clock = clock;
        this.metrics = metrics;
    }

    public Response<List<Member>> universe(Cut cut) {
        return withSlice(cut, context -> response(context, store.members(context.slice().id())));
    }

    public Response<Member> member(Cut cut, Identity kind, Object value) {
        return withSlice(cut, context -> response(context, store.member(context.slice().id(), kind, value).orElse(null)));
    }

    public Response<ListingMatch> listing(Cut cut, UUID id) {
        return withSlice(cut, context -> listingResponse(context, store.listing(context.slice().id(), id)));
    }

    public Response<ListingMatch> symbol(Cut cut, String exchange, String segment, String series, String symbol) {
        return withSlice(cut, context -> listingResponse(context,
                store.symbol(context.slice().id(), exchange, segment, series, symbol)));
    }

    public Response<ListingMatch> mapping(Cut cut, String provider, String token) {
        return withSlice(cut, context -> {
            long slice = context.slice().id();
            if (!settings.reference().requiredProvider().equals(provider) && !store.providerListed(slice, provider)) {
                return response(context.status(Status.UNSUPPORTED, "PROVIDER_UNSUPPORTED"), null);
            }
            return listingResponse(context, store.mapping(slice, provider, token));
        });
    }

    public Response<SectorView> sector(Cut cut, String id) {
        return withSlice(cut, context -> {
            var selected = context.slice().taxonomy().sectors().stream().filter(s -> s.id().equals(id)).findFirst();
            return response(context, selected.map(s -> new SectorView(s, store.sector(context.slice().id(), id))).orElse(null));
        });
    }

    public Response<WeightView> weights(Cut cut) {
        return withSlice(cut, context -> {
            var slice = context.slice();
            var weights = store.members(slice.id()).stream().map(member -> new WeightRow(member.companyId(),
                    member.securityId(), member.primaryListing().id(), member.sectorId(), member.position())).toList();
            var data = new WeightView(slice.weights(), slice.coverage(), weights);
            var availability = weightStatus(context);
            return response(context.status(availability.status(), availability.reason()), data);
        });
    }

    public Response<List<CorporateAction>> actions(Cut cut, UUID security) {
        var context = select(cut);
        return response(context, context.edition() == null ? null : store.actions(context.edition().id(), security));
    }

    public Response<List<Provenance>> lineage(Cut cut, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid lineage limit");
        var context = select(cut);
        return response(context, context.edition() == null ? null : store.editions(cut.scope(), cut.knownBefore(), limit)
                .stream().filter(e -> entitled(e, context.now())).map(Provenance::of).toList());
    }

    public Cut cut(Scope requestedScope, Instant effective, Instant known) {
        Instant current = now(clock);
        var selected = new Cut(requestedScope == null ? Scope.AUTHORITATIVE : requestedScope,
                effective == null ? current : effective, known == null ? current : known);
        checkCut(selected, current);
        return selected;
    }

    private <T> Response<T> withSlice(Cut cut, Function<Context, Response<T>> project) {
        var context = select(cut);
        return context.slice() == null ? response(context, null) : project.apply(context);
    }

    private Context select(Cut cut) {
        var current = now(clock);
        checkCut(cut, current);
        var context = new Context(cut, current, Status.AVAILABLE, null, null, null, Qualification.UNQUALIFIED);
        if (cut.scope() == Scope.AUTHORITATIVE && !settings.access().authoritativeReads()) {
            return context.status(Status.UNQUALIFIED, "AUTHORITATIVE_READS_DISABLED");
        }
        var edition = store.edition(cut.scope(), cut.knownBefore()).orElse(null);
        if (edition == null) return context.status(Status.MISSING, "NO_KNOWN_EDITION");
        if (!entitled(edition, current)) return context.status(Status.UNQUALIFIED, "SOURCE_RIGHTS_UNAVAILABLE");
        var slice = store.slice(edition.id(), cut.effectiveAt()).orElse(null);
        var qualification = cut.scope() == Scope.SYNTHETIC ? Qualification.SYNTHETIC_FIXTURE
                : Qualification.QUALIFIED_AUTHORITATIVE;
        context = new Context(cut, current, Status.AVAILABLE, null, edition, slice, qualification);
        if (store.conflicting(edition.id(), cut.knownBefore())) {
            return context.status(Status.CONFLICTING, "SOURCE_VERSION_CONFLICT_LAST_ACCEPTED");
        }
        if (slice != null && slice.exceptionEvidence() != null) {
            return context.status(Status.UNQUALIFIED, "EXCEPTIONAL_MEMBERSHIP_COUNT");
        }
        if (cut.knownBefore().isAfter(edition.manifest().publishedThrough().plus(settings.reference().maximumReferenceAge()))) {
            return context.status(Status.STALE, "REFERENCE_AGE_EXCEEDED");
        }
        return context;
    }

    private boolean entitled(ReferenceEdition e, Instant time) {
        return policy.allows(e.manifest(), e.sha256(), time)
                && (e.approvedUntil() == null || time.isBefore(e.approvedUntil()));
    }

    private static void checkCut(Cut cut, Instant current) {
        if (cut == null || cut.scope() == null || !instant(cut.effectiveAt())
                || !instant(cut.knownBefore()) || cut.knownBefore().isAfter(current)) {
            throw new IllegalArgumentException("Invalid reference cut");
        }
    }

    private Response<ListingMatch> listingResponse(Context context, Optional<ReferenceReadStore.Match> found) {
        if (found.isEmpty()) return response(context, null);
        var record = found.orElseThrow();
        var member = record.member();
        Listing listing = Stream.concat(Stream.of(member.primaryListing()), member.alternateListings().stream())
                .filter(l -> l.id().equals(record.listingId())).findFirst().orElseThrow();
        if (listing.status() == ListingStatus.SUSPENDED && context.status() == Status.AVAILABLE) {
            context = context.status(Status.UNQUALIFIED, "LISTING_SUSPENDED");
        }
        return response(context, new ListingMatch(record.listingId(), member));
    }

    private WeightStatus weightStatus(Context context) {
        var slice = context.slice();
        var weights = slice.weights();
        var coverage = slice.coverage();
        if (context.status() != Status.AVAILABLE) {
            return new WeightStatus(context.status(), context.reason(), weights, coverage);
        }
        if (weights.completeness() == Completeness.MISSING) {
            return new WeightStatus(Status.MISSING, "WEIGHT_INPUTS_MISSING", weights, coverage);
        }
        if (context.cut().knownBefore().isAfter(weights.observedThrough().plus(settings.reference().maximumWeightAge()))) {
            return new WeightStatus(Status.STALE, "WEIGHT_AGE_EXCEEDED", weights, coverage);
        }
        if (weights.completeness() == Completeness.PARTIAL) {
            return new WeightStatus(Status.PARTIAL, "WEIGHT_COVERAGE_INCOMPLETE", weights, coverage);
        }
        return new WeightStatus(Status.AVAILABLE, null, weights, coverage);
    }

    private <T> Response<T> response(Context context, T data) {
        if (context.edition() != null && !entitled(context.edition(), now(clock))) {
            context = new Context(context.cut(), context.now(), Status.UNQUALIFIED, "SOURCE_RIGHTS_UNAVAILABLE",
                    null, null, Qualification.UNQUALIFIED);
            data = null;
        }
        if (data == null && context.status() == Status.AVAILABLE) {
            context = context.status(Status.MISSING, context.slice() == null ? "NO_EFFECTIVE_SLICE" : "IDENTITY_NOT_PRESENT");
        }
        var slice = context.slice();
        var membership = slice == null ? null : new Membership(slice.from(), slice.to(),
                settings.reference().expectedMembers(), slice.memberCount(), slice.exceptionEvidence(),
                slice.calendar(), slice.taxonomy(), weightStatus(context));
        metrics.counter("sentinel.reference.queries", "status", context.status().name().toLowerCase(java.util.Locale.ROOT))
                .increment();
        return new Response<>(SCHEMA_VERSION, settings.reference().indexId(), context.cut(), context.status(),
                context.reason(), context.qualification(), context.edition() == null ? null : Provenance.of(context.edition()),
                membership, data);
    }

    private record Context(Cut cut, Instant now, Status status, String reason, ReferenceEdition edition, SliceRow slice,
                           Qualification qualification) {
        private Context status(Status value, String why) {
            return new Context(cut, now, value, why, edition, slice, qualification);
        }
    }
}
