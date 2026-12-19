package com.zerored.sentinel.basket;

import java.time.*;
import java.util.*;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;

import static com.zerored.sentinel.basket.BasketAssembly.require;
import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Repository
@ConditionalOnProperty(name="sentinel.basket.enabled",havingValue="true")
public class BasketStore {
    public record Revision(UUID id,UUID predecessor,Instant available,BasketState state) {}
    private record Head(UUID id,UUID predecessor,UUID source,Instant known,Instant available,String policy) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String prefix;
    private final CompanySnapshots snapshots;
    private final ObjectProvider<GmieRuntime> runtime;
    private final BasketAssembly assembly;
    private final GmieProgress clock;

    BasketStore(JdbcTemplate jdbc,PlatformTransactionManager manager,SentinelSettings settings,CompanySnapshots snapshots,
                ObjectProvider<GmieRuntime> runtime,BasketAssembly assembly,GmieProgress clock) {
        this.jdbc=jdbc;
        tx=new TransactionTemplate(manager);
        tx.setTimeout(45);
        prefix=settings.storage().schema()+".";
        this.snapshots=snapshots;
        this.runtime=runtime;
        this.assembly=assembly;
        this.clock=clock;
    }
    private CompanySnapshots.Revision input(UUID id,Instant before) {
        var live=runtime.getIfAvailable();
        return snapshots.read(id,before,live==null?List.of():live.installations());
    }

    public UUID persist(BasketState.Request request) {
        require(request!=null&&request.companyRevision()!=null&&request.profile()!=null&&ReferenceFormat.instant(request.start()),
                "INVALID_REQUEST");
        var source=input(request.companyRevision(),clock.now());
        require(source!=null,"NO_RETAINED_COMPANY_REVISION");
        var state=assembly.assemble(request,source,clock.now());
        var mapper=ReferenceFormat.mapper();
        var hash=MarketNormalizer.digest(mapper.writeValueAsBytes(List.of(state.version(),state.policy(),state.calendarHash())));
        var payload=mapper.writeValueAsString(state);
        return tx.execute(ignored->{
            String mode=request.profile().name();
            String horizon=state.cut().horizon().name();
            var market=state.cut().market();
            var knowledge=state.cut().knowledge();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},
                    prefix+"/basket/"+mode+"/"+horizon+"/"+state.start()+"/"+market);
            var head=jdbc.query("""
                    SELECT id,predecessor,company_revision,knowledge_cut,available_at,policy_sha256
                    FROM %1$sbasket_fixture_revision WHERE profile=? AND horizon=? AND start_cut=? AND market_cut=?
                    ORDER BY knowledge_cut DESC LIMIT 1 FOR UPDATE
                    """.formatted(prefix),(rs,i)->{
                var at=rs.getObject(5,OffsetDateTime.class);
                return new Head(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
                        rs.getObject(4,OffsetDateTime.class).toInstant(),at==null?null:at.toInstant(),rs.getString(6));
            },mode,horizon,sql(state.start()),sql(market)).stream().findFirst().orElse(null);
            require(clock.now().isBefore(state.retainUntil())&&input(source.id(),clock.now())!=null,"EVIDENCE_EXPIRED");
            if (head!=null&&head.known.equals(knowledge)) {
                require(head.source.equals(source.id())&&Objects.equals(head.predecessor,request.predecessor())
                        &&head.policy.equals(hash),"CONFLICTING_REPLAY");
                return head.id;
            }
            require(head==null?request.predecessor()==null:head.id.equals(request.predecessor())
                    &&head.available!=null&&head.available.isBefore(knowledge)&&head.known.isBefore(knowledge),"STALE_PREDECESSOR");
            for (var plan:source.state().plans().stream().filter(p->!p.rows().isEmpty())
                    .sorted(Comparator.comparing(CompanyIntelligence.PlanUse::plan)).toList()) {
                var allowed=jdbc.query("SELECT plan_id FROM "+prefix+"gmie_fixture_grant WHERE plan_id=? AND binding=?"
                                +" AND revoked_at IS NULL AND expires_at>clock_timestamp() FOR SHARE",
                        (rs,i)->rs.getObject(1,UUID.class),plan.plan(),plan.binding());
                require(!allowed.isEmpty(),"REVOKED_PLAN");
            }
            UUID id=UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO %1$sbasket_fixture_revision(id,predecessor,company_revision,profile,horizon,start_cut,
                      market_cut,knowledge_cut,policy_sha256,payload,retain_until) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """.formatted(prefix),id,request.predecessor(),source.id(),mode,horizon,sql(state.start()),sql(market),
                    sql(knowledge),hash,payload,sql(state.retainUntil()));
            return id;
        });
    }

    int purgeExpired() {
        return jdbc.update("""
                DELETE FROM %1$sbasket_fixture_revision WHERE id IN (
                    SELECT id FROM %1$sbasket_fixture_revision WHERE retain_until<=clock_timestamp()
                    ORDER BY retain_until LIMIT 64 FOR UPDATE SKIP LOCKED)
                """.formatted(prefix));
    }

    public boolean witness(UUID id) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Basket publication requires committed inputs");
        var ids=jdbc.query("SELECT company_revision FROM "+prefix+"basket_fixture_revision WHERE id=? AND retain_until>clock_timestamp()",
                (rs,i)->rs.getObject(1,UUID.class),id);
        if (ids.isEmpty()||input(ids.getFirst(),clock.now())==null) return false;
        jdbc.update("UPDATE "+prefix+"basket_fixture_revision SET available_at=clock_timestamp()"
                +" WHERE id=? AND available_at IS NULL AND retain_until>clock_timestamp()",id);
        return read(id,clock.now())!=null;
    }

    public Revision read(UUID id,Instant before) {
        require(ReferenceFormat.instant(before)&&!before.isAfter(clock.now()),"INVALID_READ_CLOCK");
        var row=jdbc.query("""
                SELECT predecessor,available_at,payload FROM %1$sbasket_fixture_revision
                WHERE id=? AND available_at<? AND retain_until>clock_timestamp()
                """.formatted(prefix),(rs,i)->new Revision(id,rs.getObject(1,UUID.class),
                rs.getObject(2,OffsetDateTime.class).toInstant(),
                ReferenceFormat.mapper().readValue(rs.getString(3),BasketState.class)),id,sql(before))
                .stream().findFirst().orElse(null);
        if (row==null||input(row.state().companyRevision(),before)==null||!assembly.retained(row.state(),clock.now())) return null;
        return row;
    }
}
