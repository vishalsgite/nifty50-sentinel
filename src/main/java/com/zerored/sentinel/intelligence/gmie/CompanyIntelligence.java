package com.zerored.sentinel.intelligence.gmie;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.financial.FinancialController;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.market.MarketData.Observation;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.technical.TechnicalController;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Service
public class CompanyIntelligence {
    public enum Profile { MARKET_ONLY,GMIE_SYNTHETIC }

    public record Cut(Profile profile,Instant market,Instant knowledge,ForecastHorizon horizon) {
        public Cut {
            if (profile==null||horizon==null||!ReferenceFormat.instant(market)||!ReferenceFormat.instant(knowledge)
                    ||knowledge.isBefore(market)) throw new IllegalArgumentException("Invalid company intelligence cut");
        }
    }

    public record Price(UUID revision,int paise,Instant exchangeAt,Instant lastTradeAt,Instant durableAt,
                        String rights,Instant expires,Instant from,Instant to) {}
    public record Feature(UUID revision,Instant market,Instant inputCut,Instant knownAt,
                          int numerical,Map<String,Integer> withheld,Map<String,BigDecimal> participation) {
        static Feature of(CalculationLedger.Revision value) {
            var payload=ReferenceFormat.mapper().readTree(value.payload());
            var rows=payload.has("calculations")?payload.path("calculations"):payload.path("result").path("values");
            var reasons=new java.util.TreeMap<String,Integer>();
            var signals=new java.util.TreeMap<String,BigDecimal>();
            int count=0;
            for (var row:rows) {
                var key=row.path("definition").path("key").asString();
                if (row.path("value").isNumber()) {
                    count++;
                    if (Set.of("interval_volume","interval_rvol","rvol").contains(key))
                        signals.put(key,row.path("value").decimalValue());
                    if (Set.of("sma_distance","momentum").contains(key)&&row.path("window").isNumber())
                        signals.put(key+"/"+row.path("window").asInt(),row.path("value").decimalValue());
                } else reasons.merge(row.path("reason").asString("UNAVAILABLE"),1,Integer::sum);
            }
            return new Feature(value.id(),value.marketCut(),value.inputCut(),value.knownAt(),count,
                    Map.copyOf(reasons),Map.copyOf(signals));
        }
    }
    public record TargetUse(String status,UUID plan,String target) {}
    public record Company(UUID company,UUID issuer,UUID security,String isin,UUID listing,String sector,
                          BigDecimal weight,String marketState,Price price,String technicalState,Map<String,Feature> technical,
                          String financialState,List<Feature> financial,TargetUse direct,TargetUse sectorIntelligence,String anchorState,Map<String,String> timeframes) {}
    public record PlanUse(UUID plan,String binding,String status,UUID request,Instant sourceDecision,Instant httpReceivedAt,
                          Instant durableAt,Instant expires,List<GmieWire.Row> rows) {}
    public record Event(String economicId,String revision,List<String> contexts) {}
    public record Population(int count,BigDecimal originalWeight) {}
    public record Coverage(int expectedCompanies,Map<String,Integer> directStates,int expectedSectors,
                           Map<String,Integer> sectorStates,Integer reportedWeights,BigDecimal coveredWeight,
                           BigDecimal uncoveredWeight,boolean crossPlanSnapshotProven,Map<String,Population> dimensions,int anchorSeconds) {}
    public record Snapshot(String horizonVersion,Cut cut,UUID referenceEdition,String taxonomy,String taxonomyVersion,
                           Instant retainUntil,Coverage coverage,List<Company> companies,List<PlanUse> plans,List<Event> economicEvents) {}

    private final JdbcTemplate jdbc;
    private final String prefix;
    private final ReferenceQueryService reference;
    private final GmieProgress gmie;
    private final ObjectProvider<TechnicalController> technical;
    private final ObjectProvider<FinancialController> financial;
    private final int expected;
    private final AnchorPolicy anchors;

    public CompanyIntelligence(JdbcTemplate jdbc,SentinelSettings settings,ReferenceQueryService reference,GmieProgress gmie,
                               ObjectProvider<TechnicalController> technical,ObjectProvider<FinancialController> financial,AnchorPolicy anchors) {
        this.anchors=anchors;
        this.jdbc=jdbc;
        this.prefix=settings.storage().schema()+".";
        this.reference=reference;
        this.gmie=gmie;
        this.technical=technical;
        this.financial=financial;
        this.expected=settings.reference().expectedMembers();
    }

    public Snapshot assemble(Cut cut,List<GmieInstallation> installations,Duration freshness) {
        var authority=reference.universe(reference.cut(ReferenceData.Scope.SYNTHETIC,cut.market(),cut.knowledge()));
        if (authority.status()!=ReferenceQuery.Status.AVAILABLE||authority.data()==null
                ||authority.data().size()!=expected) throw new IllegalArgumentException("Effective synthetic cohort unavailable");

        Instant expiry=gmie.now().plus(Duration.ofMinutes(15));
        if (authority.provenance().approvalExpiresAt()!=null) expiry=min(expiry,authority.provenance().approvalExpiresAt());
        UUID edition=authority.provenance().editionId();
        var taxonomy=authority.membership().taxonomy();
        var loaded=new ArrayList<PlanUse>();
        var companyTargets=new LinkedHashMap<UUID,TargetUse>();
        var sectors=new LinkedHashMap<String,TargetUse>();
        if (cut.profile()==Profile.GMIE_SYNTHETIC&&cut.horizon().supportedByGmie()) {
            for (var installation:installations) {
                if (!installation.referenceEdition().equals(edition)||!installation.plan().minutes().contains(cut.horizon().minutes())) continue;
                var view=gmie.latest(installation,cut.horizon().minutes(),cut.market(),cut.knowledge(),freshness);
                var rows=targets(installation,authority,view,companyTargets,sectors);
                var root=view.frame();
                if (root!=null&&GmieWire.V2.equals(root.schema())) {
                    rows=root.rows().stream().filter(row->!row.fields().containsKey("value")
                            ||root.decision().equals(cut.market().toString())).toList();
                }
                if (root!=null) expiry=min(expiry,view.expires());
                loaded.add(new PlanUse(installation.plan().id(),installation.binding(),view.status(),view.request(),
                        root==null?null:Instant.parse(root.decision()),view.received(),view.available(),view.expires(),rows));
            }
        }
        String defaultState=cut.profile()==Profile.MARKET_ONLY?"MARKET_ONLY":cut.horizon().supportedByGmie()?"MISSING":"UNSUPPORTED";
        var output=new ArrayList<Company>();
        var directStates=new LinkedHashMap<String,Integer>();
        var sectorStates=new LinkedHashMap<String,Integer>();
        var seenSectors=new LinkedHashSet<String>();
        BigDecimal covered=BigDecimal.ZERO;
        int reportedWeights=0;
        var featureIds=new ArrayList<UUID>();
        var marketCoverage=authority.membership().weights();
        boolean qualifiedWeight=marketCoverage.status()==ReferenceQuery.Status.AVAILABLE
                ||marketCoverage.status()==ReferenceQuery.Status.PARTIAL;
        var technicalEngine=technical.getIfAvailable();
        var financialEngine=financial.getIfAvailable();
        for (var member:authority.data()) {
            var direct=companyTargets.getOrDefault(member.companyId(),new TargetUse(defaultState,null,null));
            var sector=sectors.getOrDefault(member.sectorId(),new TargetUse(defaultState,null,null));
            directStates.merge(direct.status(),1,Integer::sum);
            if (seenSectors.add(member.sectorId())) sectorStates.merge(sector.status(),1,Integer::sum);
            var weight=qualifiedWeight&&member.position()!=null?member.position().fraction():null;
            if (weight!=null) {
                reportedWeights++;
                if ("QUALIFIED".equals(direct.status())) covered=covered.add(weight);
            }
            var price=price(member,authority,cut);
            if (price!=null) expiry=min(expiry,price.expires());
            var tech=new LinkedHashMap<String,Feature>();
            var frames=new LinkedHashMap<String,String>();
            if (technicalEngine!=null) {
                technicalEngine.companyFeatures(member.primaryListing().id(),cut.market(),cut.knowledge(),frames).forEach((name,value)->{
                    tech.put(name,Feature.of(value));
                    featureIds.add(value.id());
                });
            }
            var fundamentals=financialEngine==null?List.<Feature>of():financialEngine.companyFeatures(member.issuerId(),
                    member.primaryListing().id(),cut.market(),cut.knowledge()).stream().map(Feature::of).toList();
            fundamentals.forEach(feature->featureIds.add(feature.revision()));
            output.add(new Company(member.companyId(),member.issuerId(),member.securityId(),member.isin(),member.primaryListing().id(),
                    member.sectorId(),weight,price==null?"WITHHELD":"QUALIFIED",price,
                    tech.isEmpty()?"WITHHELD":tech.size()==3?"QUALIFIED":"PARTIAL",Map.copyOf(tech),
                    fundamentals.isEmpty()?"WITHHELD":"QUALIFIED",fundamentals,direct,sector,anchors.status(cut,price),Map.copyOf(frames)));
        }
        if (!featureIds.isEmpty()) {
            var marks=String.join(",",java.util.Collections.nCopies(featureIds.size(),"?"));
            var known=jdbc.queryForObject("SELECT min(retain_until) FROM "+prefix+
                    "calculation_revision WHERE id IN ("+marks+")",OffsetDateTime.class,featureIds.toArray());
            if (known!=null) expiry=min(expiry,known.toInstant());
        }
        var coverage=new Coverage(expected,Map.copyOf(directStates),seenSectors.size(),Map.copyOf(sectorStates),
                qualifiedWeight?reportedWeights:null,qualifiedWeight?covered:null,
                qualifiedWeight?BigDecimal.ONE.subtract(covered).max(BigDecimal.ZERO):null,false,dimensions(output,reportedWeights==expected),anchors.seconds(cut.horizon()));
        var eligible=new java.util.HashSet<List<String>>();
        java.util.stream.Stream.concat(companyTargets.values().stream(),sectors.values().stream())
                .filter(use->"QUALIFIED".equals(use.status())).forEach(use->eligible.add(List.of(use.plan().toString(),use.target())));
        var filtered=loaded.stream().map(plan->new PlanUse(plan.plan(),plan.binding(),plan.status(),plan.request(),plan.sourceDecision(),
                plan.httpReceivedAt(),plan.durableAt(),plan.expires(),plan.rows().stream().filter(row->
                !row.family().startsWith("COMPANY")&&!row.family().startsWith("SECTOR")||eligible.contains(
                        List.of(plan.plan().toString(),row.fields().getOrDefault("target",row.subject())))).toList())).toList();
        var events=new LinkedHashMap<List<String>,Set<String>>();
        for (var plan:filtered) for (var row:plan.rows()) {
            if (row.family().endsWith("_NEWS")&&Set.of("QUALIFIED","CORRECTION","WITHDRAWAL").contains(row.state())) {
                events.computeIfAbsent(List.of(row.subject(),row.revision()),ignored->new LinkedHashSet<>())
                        .add(row.family()+"/"+row.fields().get("target"));
            }
        }
        return new Snapshot(ForecastHorizon.VERSION,cut,edition,taxonomy.id(),taxonomy.version(),expiry,coverage,List.copyOf(output),
                filtered,events.entrySet().stream().map(event->new Event(event.getKey().getFirst(),event.getKey().getLast(),
                        List.copyOf(event.getValue()))).toList());
    }

    static Map<String,Population> dimensions(List<Company> rows,boolean weights) {
        var result=new LinkedHashMap<String,Population>();
        java.util.function.BiConsumer<String,java.util.function.Predicate<Company>> add=(name,test)->{
            var valid=rows.stream().filter(test).toList();
            result.put(name,new Population(valid.size(),weights?valid.stream().map(Company::weight)
                    .reduce(BigDecimal.ZERO,BigDecimal::add):null));
        };
        add.accept("membership",c->true);
        add.accept("observed",c->c.price()!=null);
        add.accept("anchor",c->"ELIGIBLE".equals(c.anchorState()));
        for (var frame:List.of("MINUTE","FIVE_MINUTES","FIFTEEN_MINUTES"))
            add.accept(frame,c->c.technical().containsKey(frame));
        add.accept("financial",c->!c.financial().isEmpty());
        add.accept("direct",c->"QUALIFIED".equals(c.direct().status()));
        add.accept("sector",c->"QUALIFIED".equals(c.sectorIntelligence().status()));
        add.accept("marketInputs",c->"ELIGIBLE".equals(c.anchorState())&&c.technical().size()==3
                &&c.technical().values().stream().allMatch(f->f.numerical()>0));
        // The exchange has no proof of an atomic evidence epoch across plans.
        add.accept("crossPlanCoherent",c->false);
        return Map.copyOf(result);
    }

    private List<GmieWire.Row> targets(GmieInstallation installed,ReferenceQuery.Response<List<ReferenceData.Member>> authority,
                                      GmieProgress.Visible view,Map<UUID,TargetUse> companies,Map<String,TargetUse> sectorUses) {
        var frame=view.frame();
        var allowed=new LinkedHashSet<String>();
        var main=new LinkedHashMap<String,GmieWire.Row>();
        if (frame!=null) {
            frame.rows().stream().filter(r->r.family().equals("COMPANY")||r.family().equals("SECTOR"))
                    .forEach(r->main.put(r.subject(),r));
        }
        var local=new LinkedHashMap<UUID,ReferenceData.Member>();
        authority.data().forEach(member->local.put(member.companyId(),member));
        installed.companies().forEach((key,binding)->{
            var member=local.get(binding.company());
            if (member==null) return;
            boolean same=member.issuerId().equals(binding.issuer())&&member.securityId().equals(binding.security())
                    &&member.isin().equals(binding.isin())&&member.primaryListing().id().equals(binding.listing())
                    &&member.primaryListing().status()==ReferenceData.ListingStatus.ACTIVE;
            var state=same?targetState(main.get(key),installed.upstreamAuthority(),view.status()):"CONFLICTING";
            if (state.equals("QUALIFIED")) allowed.add(key);
            companies.merge(binding.company(),new TargetUse(state,installed.plan().id(),key),CompanyIntelligence::conflicting);
        });
        var taxonomy=authority.membership().taxonomy();
        Set<String> represented=new java.util.HashSet<>();
        authority.data().forEach(m->represented.add(m.sectorId()));
        installed.sectors().forEach((key,binding)->{
            if (!represented.contains(binding.sector())) return;
            var row=main.get(key);
            boolean compatible=taxonomy.id().equals(binding.taxonomy())&&taxonomy.version().equals(binding.version())
                    &&(row==null||!row.state().equals("QUALIFIED")
                        ||binding.taxonomy().equals(row.fields().get("taxonomy"))&&binding.version().equals(row.fields().get("taxonomyVersion")));
            var state=compatible?targetState(row,installed.upstreamAuthority(),view.status()):"CONFLICTING";
            if (state.equals("QUALIFIED")) allowed.add(key);
            sectorUses.merge(binding.sector(),new TargetUse(state,installed.plan().id(),key),CompanyIntelligence::conflicting);
        });
        if (frame==null) return List.of();
        var rows=new ArrayList<GmieWire.Row>();
        for (var row:frame.rows()) {
            var target=row.fields().getOrDefault("target",row.subject());
            if (!row.family().equals("EXTERNAL_REFERENCE")&&!allowed.contains(target)) continue;
            if (row.predecessor()!=null&&row.family().endsWith("_NEWS")
                    &&!gmie.knownPredecessor(installed,row.family(),row.subject(),row.predecessor(),view.available())) {
                rows.add(new GmieWire.Row(row.family(),row.subject(),row.revision(),row.predecessor(),
                        "UNRESOLVED_REPLACEMENT",Map.of("target",target),List.of()));
            } else {
                rows.add(row);
            }
        }
        return List.copyOf(rows);
    }

    private static TargetUse conflicting(TargetUse a,TargetUse b) {
        return new TargetUse("CONFLICTING",null,null);
    }

    private static String targetState(GmieWire.Row row,String authority,String requestStatus) {
        if (row==null) return requestStatus.equals("COMPLETE")?"MISSING":requestStatus;
        return switch (row.state()) {
            case "QUALIFIED" -> {
                if (!authority.equals(row.fields().get("authorityVersion"))) yield "CONFLICTING";
                yield "MEMBER".equals(row.fields().get("effectiveMembership"))
                        &&"MEMBER".equals(row.fields().get("decisionMembership"))
                        &&"true".equals(row.fields().get("coverageSufficient"))&&!row.evidence().isEmpty()
                        &&row.evidence().stream().allMatch(e->e.committed()!=null)?"QUALIFIED":"WITHHELD";
            }
            case "AUTHORIZATION_DENIED" -> "DENIED";
            case "SCOPE_MISMATCH","AMBIGUOUS_IDENTITY" -> "CONFLICTING";
            case "UNSUPPORTED_TAXONOMY" -> "UNSUPPORTED";
            case "TEMPORALLY_UNAVAILABLE","HISTORICAL_EVIDENCE_UNAVAILABLE" -> "STALE";
            default -> "WITHHELD";
        };
    }

    public Price price(ReferenceData.Member member,ReferenceQuery.Response<?> authority,Cut cut) {
        return jdbc.query("""
                SELECT o.body,x.durable_seen_at FROM %1$smarket_observation o JOIN %1$smarket_outbox x
                    ON x.id=o.id AND x.received_at=o.received_at
                WHERE o.scope='SYNTHETIC' AND o.security_id=? AND o.exchange_at>=? AND o.exchange_at<?
                    AND x.durable_seen_at<? AND o.reference_edition=? AND o.retain_until>clock_timestamp()
                    AND NOT EXISTS(SELECT 1 FROM %1$sanalytical_source_withdrawal w WHERE w.source_kind='MARKET'
                        AND w.source_id=o.id AND w.available_at<?)
                ORDER BY o.exchange_at DESC,o.received_at DESC,x.sequence DESC LIMIT 1
                """.formatted(prefix),(rs,i)->{
                    var input=ReferenceFormat.mapper().readValue(rs.getString(1),Observation.class);
                    var quote=input.quote();
                    var calendar=authority.membership().calendar();
                    if (!member.primaryListing().id().equals(input.instrument().listingId())||!input.session().continuous()
                            ||!calendar.id().equals(input.session().calendarId())||!calendar.version().equals(input.session().calendarVersion())
                            ||!calendar.evidence().equals(input.session().evidence())||quote.lastPricePaise()==null||quote.lastPricePaise()<=0
                            ||quote.lastTradeAt()==null||quote.lastTradeAt().isAfter(quote.exchangeAt())
                            ||quote.lastTradeAt().isBefore(cut.market().minusSeconds(300))) return null;
                    return new Price(input.id(),quote.lastPricePaise(),quote.exchangeAt(),quote.lastTradeAt(),
                            rs.getObject(2,OffsetDateTime.class).toInstant(),input.rightsId(),input.retainUntil(),input.session().from(),input.session().to());
                },member.securityId(),sql(cut.market().minusSeconds(300)),sql(cut.market()),sql(cut.knowledge()),
                authority.provenance().editionId(),sql(cut.knowledge())).stream().filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    private static Instant min(Instant a,Instant b) { return a.isBefore(b)?a:b; }
}
