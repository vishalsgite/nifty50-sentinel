package com.zerored.sentinel.intelligence.gmie;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQueryService;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

@Repository
@DependsOnDatabaseInitialization
public class CompanySnapshots {
    public record Revision(UUID id,UUID predecessor,Instant available,CompanyIntelligence.Snapshot state) {}

    private final JdbcTemplate jdbc;
    private final String prefix;
    private final TransactionTemplate transactions;
    private final ReferenceQueryService reference;
    private final GmieProgress progress;

    public CompanySnapshots(JdbcTemplate jdbc,SentinelSettings settings,PlatformTransactionManager manager,
                            ReferenceQueryService reference,GmieProgress progress) {
        this.jdbc=jdbc;
        this.prefix=settings.storage().schema()+".";
        this.transactions=new TransactionTemplate(manager);
        this.transactions.setTimeout(10);
        this.reference=reference;
        this.progress=progress;
    }

    public UUID find(CompanyIntelligence.Cut cut) {
        return jdbc.query("""
                SELECT id FROM %1$scompany_fixture_revision WHERE profile=? AND market_cut=? AND knowledge_cut=? AND horizon=?
                """.formatted(prefix),(rs,i)->rs.getObject(1,UUID.class),cut.profile().name(),sql(cut.market()),
                sql(cut.knowledge()),cut.horizon().name()).stream().findFirst().orElse(null);
    }

    public UUID persist(CompanyIntelligence.Snapshot state) {
        return transactions.execute(ignored->{
            var cut=state.cut();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},
                    prefix+"company-fixture/"+cut.profile()+"/"+cut.market()+"/"+cut.horizon());
            var priorId=find(cut);
            if (priorId!=null) return priorId;
            var head=jdbc.query("""
                    SELECT id,knowledge_cut,available_at FROM %1$scompany_fixture_revision
                    WHERE profile=? AND market_cut=? AND horizon=? ORDER BY knowledge_cut DESC LIMIT 1
                    """.formatted(prefix),(rs,n)->new Head(rs.getObject(1,UUID.class),
                    rs.getObject(2,OffsetDateTime.class).toInstant(),rs.getObject(3,OffsetDateTime.class)!=null),
                    cut.profile().name(),sql(cut.market()),cut.horizon().name()).stream().findFirst().orElse(null);
            if (head!=null&&(!head.known()||!head.cut().isBefore(cut.knowledge()))) {
                throw new IllegalArgumentException("Company revisions require an available predecessor and increasing knowledge");
            }
            if (!progress.now().isBefore(state.retainUntil())) {
                throw new IllegalArgumentException("Company evidence expired before persistence");
            }
            // Lock exact grants in stable order, so a concurrent revocation serializes with storage.
            var plans=state.plans().stream().filter(plan->!plan.rows().isEmpty())
                    .sorted(java.util.Comparator.comparing(CompanyIntelligence.PlanUse::plan)).toList();
            for (var plan:plans) {
                var allowed=jdbc.query("""
                        SELECT plan_id FROM %1$sgmie_fixture_grant
                        WHERE plan_id=? AND binding=? AND revoked_at IS NULL AND expires_at>clock_timestamp() FOR SHARE
                        """.formatted(prefix),(rs,i)->rs.getObject(1,UUID.class),plan.plan(),plan.binding());
                if (allowed.isEmpty()) throw new IllegalArgumentException("Company intelligence rights changed before persistence");
            }
            var id=UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO %1$scompany_fixture_revision(id,profile,market_cut,knowledge_cut,horizon,reference_edition,
                         predecessor,payload,retain_until) VALUES (?,?,?,?,?,?,?,?,?)
                    """.formatted(prefix),id,cut.profile().name(),sql(cut.market()),sql(cut.knowledge()),cut.horizon().name(),
                    state.referenceEdition(),head==null?null:head.id(),ReferenceFormat.mapper().writeValueAsString(state),
                    sql(state.retainUntil()));
            return id;
        });
    }

    public boolean witness(UUID id) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Company revision witness requires a separate transaction");
        }
        jdbc.update("""
                UPDATE %1$scompany_fixture_revision SET available_at=clock_timestamp()
                WHERE id=? AND available_at IS NULL AND retain_until>clock_timestamp()
                """.formatted(prefix),id);
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM %1$scompany_fixture_revision WHERE id=? AND available_at IS NOT NULL
                    AND retain_until>clock_timestamp())
                """.formatted(prefix),Boolean.class,id));
    }

    public Revision read(UUID id,Instant before,List<GmieInstallation> installed) {
        var row=jdbc.query("""
                SELECT predecessor,available_at,payload FROM %1$scompany_fixture_revision
                WHERE id=? AND available_at<? AND retain_until>clock_timestamp()
                """.formatted(prefix),(rs,i)->new Revision(id,rs.getObject(1,UUID.class),
                rs.getObject(2,OffsetDateTime.class).toInstant(),ReferenceFormat.mapper().readValue(rs.getString(3),
                CompanyIntelligence.Snapshot.class)),id,sql(before)).stream().findFirst().orElse(null);
        if (row==null) return null;
        var cut=row.state().cut();
        var authority=reference.universe(reference.cut(ReferenceData.Scope.SYNTHETIC,cut.market(),cut.knowledge()));
        if (authority.status()!=ReferenceQuery.Status.AVAILABLE
                ||!row.state().referenceEdition().equals(authority.provenance().editionId())) return null;
        for (var plan:row.state().plans()) {
            if (!plan.rows().isEmpty()&&installed.stream().noneMatch(i->
                    i.plan().id().equals(plan.plan())&&i.binding().equals(plan.binding())&&progress.entitled(i))) {
                return null;
            }
        }
        return row;
    }

    private record Head(UUID id,Instant cut,boolean known) {}
}
