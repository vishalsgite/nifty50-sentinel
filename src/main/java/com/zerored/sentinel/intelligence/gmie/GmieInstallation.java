package com.zerored.sentinel.intelligence.gmie;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;

/** Explicit synthetic retention grant and target mappings for one immutable installed plan. */
public record GmieInstallation(GmieFixtureClient.Plan plan,UUID referenceEdition,String upstreamAuthority,
                               String rightsReference,Instant storeUntil,String credentialProperty,
                               Map<String, Company> companies,Map<String, Sector> sectors) {
    public record Company(UUID company,UUID issuer,UUID security,String isin,UUID listing) {
        public Company {
            Objects.requireNonNull(company);
            Objects.requireNonNull(issuer);
            Objects.requireNonNull(security);
            Objects.requireNonNull(listing);
            if (isin==null||!isin.matches("[A-Z]{2}[A-Z0-9]{9}[0-9]")) {
                throw new IllegalArgumentException("Invalid installed GMIE ISIN");
            }
        }
    }
    public record Sector(String taxonomy,String version,String sector) {
        public Sector {
            GmieWire.identifier(taxonomy);
            GmieWire.identifier(version);
            GmieWire.identifier(sector);
        }
    }

    public GmieInstallation {
        Objects.requireNonNull(plan);
        Objects.requireNonNull(referenceEdition);
        GmieWire.identifier(upstreamAuthority);
        GmieWire.identifier(rightsReference);
        if (!ReferenceFormat.instant(storeUntil)||!ReferenceFormat.instant(plan.expires())
                ||storeUntil.isAfter(plan.expires())||credentialProperty==null
                ||!credentialProperty.matches("SENTINEL_GMIE_TOKEN_[A-Z0-9_]{1,40}")) {
            throw new IllegalArgumentException("Explicit synthetic GMIE retention and credential reference required");
        }
        companies=Map.copyOf(new java.util.TreeMap<>(companies));
        sectors=Map.copyOf(new java.util.TreeMap<>(sectors));
        if (companies.size()+sectors.size()!=plan.targets().size()||companies.values().stream().distinct().count()!=companies.size()
                ||sectors.values().stream().distinct().count()!=sectors.size()
                ||companies.keySet().stream().anyMatch(key->plan.targets().get(key)!=GmieFixtureClient.Target.COMPANY)
                ||sectors.keySet().stream().anyMatch(key->plan.targets().get(key)!=GmieFixtureClient.Target.SECTOR)) {
            throw new IllegalArgumentException("GMIE mappings must bind the exact installed plan targets");
        }
    }

    public String binding() {
        // Canonicalize maps and sets so installations can resume across JVM invocations.
        java.util.List<Object> fields=java.util.List.of(plan.id(),plan.schema(),plan.scope(),plan.recipient(),plan.policy(),
                new java.util.TreeSet<>(plan.minutes()),new java.util.TreeMap<>(plan.targets()),
                plan.quoteCells().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(cell->{
                    var quote=cell.getValue();
                    return java.util.List.of(cell.getKey(),quote.dataset(),quote.instrument(),quote.definition(),quote.unit(),
                            quote.basis(),quote.calendar(),quote.role(),quote.maximumAge().toString(),
                            new java.util.TreeSet<>(quote.minutes()),quote.numericAllowed());
                }).toList(),plan.expires(),referenceEdition,upstreamAuthority,rightsReference,storeUntil,credentialProperty,
                new java.util.TreeMap<>(companies),new java.util.TreeMap<>(sectors));
        return MarketNormalizer.digest(ReferenceFormat.mapper().writeValueAsBytes(fields));
    }
}
