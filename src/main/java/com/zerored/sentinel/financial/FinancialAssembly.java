package com.zerored.sentinel.financial;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.zerored.sentinel.market.MarketData.Observation;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceData.ListingStatus;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.reference.store.ReferenceReadStore.Identity;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.zerored.sentinel.financial.FinancialFacts.*;
import static com.zerored.sentinel.intelligence.CalculationLedger.*;

final class FinancialAssembly {
    private final JdbcTemplate jdbc;
    private final String prefix;
    private final ReferenceQueryService reference;
    private final FinancialSettings settings;
    private final tools.jackson.databind.json.JsonMapper json=ReferenceFormat.mapper();

    FinancialAssembly(JdbcTemplate jdbc,String schema,ReferenceQueryService reference,FinancialSettings settings) {
        this.jdbc=jdbc;this.prefix=schema+".";this.reference=reference;this.settings=settings;
    }

    record Authority(ReferenceQuery.Cut cut,com.zerored.sentinel.reference.ReferenceData.Member member,UUID edition,Instant retainUntil) {}
    record Quote(Price price,Instant retainUntil) {}

    Authority authority(Context context,Instant market,Instant known) {
        if(context==null)throw new IllegalArgumentException("Missing reporting context");
        var cut=reference.cut(Scope.SYNTHETIC,market,known);
        var selected=reference.member(cut,Identity.ISSUER,context.issuer());
        if(selected.status()!=ReferenceQuery.Status.AVAILABLE||selected.data()==null
                ||!context.company().equals(selected.data().companyId())
                ||settings.sectors().get(selected.data().sectorId())!=context.sector()
                ||!context.taxonomyEdition().equals(selected.membership().taxonomy().version())) {
            throw new IllegalArgumentException("No matching synthetic issuer and taxonomy evidence");
        }
        return new Authority(cut,selected.data(),selected.provenance().editionId(),selected.provenance().approvalExpiresAt());
    }

    java.util.List<com.zerored.sentinel.reference.ReferenceData.CorporateAction> actions(Authority authority) {
        var selected=reference.actions(authority.cut(),null);
        if(selected.status()!=ReferenceQuery.Status.AVAILABLE||selected.data()==null) {
            throw new IllegalArgumentException("Synthetic corporate-action evidence unqualified");
        }
        var applicable=selected.data().stream().filter(a->authority.member().issuerId().equals(a.issuerId())
                &&(a.securityId()==null||authority.member().securityId().equals(a.securityId()))).limit(251).toList();
        if(applicable.size()>250)throw new IllegalArgumentException("Synthetic corporate-action evidence exceeds bound");
        return applicable;
    }

    Quote price(Authority identity,UUID listing,Cut cut) {
        if(listing==null)return null;
        var member=identity.member();
        if(!listing.equals(member.primaryListing().id())||member.primaryListing().status()!=ListingStatus.ACTIVE) {
            throw new IllegalArgumentException("Synthetic cash listing unavailable");
        }
        return jdbc.query("""
                SELECT o.body,x.durable_seen_at FROM %1$smarket_observation o JOIN %1$smarket_outbox x ON x.id=o.id
                WHERE o.scope='SYNTHETIC' AND o.security_id=? AND o.exchange_at>=? AND o.exchange_at<?
                  AND x.durable_seen_at<? AND o.retain_until>clock_timestamp()
                  AND NOT EXISTS (SELECT 1 FROM %1$sanalytical_source_withdrawal w
                    WHERE w.source_kind='MARKET' AND w.source_id=o.id AND w.witnessed_at<?)
                ORDER BY o.exchange_at DESC,o.received_at DESC,x.sequence DESC LIMIT 20
                """.formatted(prefix),(rs,i)->{
                    Observation observation=json.readValue(rs.getString(1),Observation.class);
                    var p=observation.quote();
                    if(!listing.equals(observation.instrument().listingId())||!identity.edition().equals(observation.referenceEdition())
                            ||!observation.session().continuous()||p.lastPricePaise()==null||p.lastTradeAt()==null
                            ||p.lastTradeAt().isBefore(observation.session().from())||p.lastTradeAt().isAfter(p.exchangeAt())
                            ||p.exchangeAt().plusSeconds(1).isAfter(cut.market())
                            ||p.lastTradeAt().plusSeconds(1).isAfter(cut.market()))return null;
                    var price=new Price(listing,member.securityId(),member.issuerId(),BigDecimal.valueOf(p.lastPricePaise(),2),p.lastTradeAt(),
                            instant(rs.getObject(2,java.time.OffsetDateTime.class)),ValuationMath.RAW_COMMON,observation.id().toString(),
                            p.exchangeAt().plusSeconds(1));
                    return new Quote(price,observation.retainUntil());
                },member.securityId(),sql(cut.market().minus(settings.maxPriceAge())),sql(cut.market()),sql(cut.knowledge()),sql(cut.knowledge()))
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }
}
