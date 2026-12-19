package com.zerored.sentinel.market.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.intelligence.gmie.*;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceQueryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.Profile.*;
import static org.assertj.core.api.Assertions.*;

class CompanyIntelligencePostgresIT {
    @TempDir Path files;

    @Test void qualifiesExactEffectiveCohortAndRetainsOnlyAuthorizedImmutableViews() throws Exception {
        try (var fixture=new MarketQaSupport(files)) {
            var progress=fixture.context.getBean(GmieProgress.class);
            var snapshots=fixture.context.getBean(CompanySnapshots.class);
            var assembler=fixture.context.getBean(CompanyIntelligence.class);
            var references=fixture.context.getBean(ReferenceQueryService.class);
            var market=MarketQaSupport.witnessedCut(progress);
            var authority=references.universe(references.cut(ReferenceData.Scope.SYNTHETIC,market,market));
            var planned=GmieOperationalFixture.plans(authority,market.plusSeconds(180));
            var first=planned.getFirst();
            var second=planned.getLast();
            for (var plan:planned) {
                progress.install(plan);
                progress.enqueue(plan,market,5,Duration.ofMinutes(2));
            }
            var stale=progress.claim(first,Duration.ofSeconds(30));
            fixture.jdbc.update("UPDATE "+fixture.table("gmie_fixture_request")+" SET lease_until=clock_timestamp()-interval '1 second' WHERE id=?",stale.id());
            var replacement=progress.claim(first,Duration.ofSeconds(30));
            assertThat(replacement.id()).isEqualTo(stale.id());
            assertThat(replacement.fence()).isNotEqualTo(stale.fence());
            assertThat(progress.complete(first,stale,GmieOperationalFixture.receipt(first,stale,MarketQaSupport.witnessedCut(progress),List.of()))).isFalse();
            var transaction=new TransactionTemplate(fixture.context.getBean(PlatformTransactionManager.class));
            var interruptedCut=transaction.execute(ignored->{
                assertThat(progress.complete(first,replacement,GmieOperationalFixture.receipt(first,replacement,MarketQaSupport.witnessedCut(progress),List.of()))).isTrue();
                assertThatIllegalStateException().isThrownBy(progress::witness);
                return MarketQaSupport.witnessedCut(progress);
            });
            assertThat(progress.latest(first,5,market,interruptedCut,Duration.ofMinutes(2)).frame()).isNull();

            try (var reopened=MarketQaSupport.start(fixture.schema,files)) {
                var restarted=reopened.getBean(GmieProgress.class);
                assertThat(restarted.witness()).isOne();
                assertThat(restarted.witness()).isZero();
                assertThat(restarted.latest(first,5,market,interruptedCut,Duration.ofMinutes(2)).frame()).isNull();
                assertThat(restarted.latest(first,5,market,restarted.now(),Duration.ofMinutes(2)).frame()).isNotNull();
            }
            var partialCut=new CompanyIntelligence.Cut(GMIE_SYNTHETIC,market,MarketQaSupport.witnessedCut(progress),ForecastHorizon.M5);
            var partial=assembler.assemble(partialCut,planned,Duration.ofMinutes(2));
            assertThat(partial.coverage().directStates()).containsEntry("QUALIFIED",25).containsEntry("MISSING",25);
            var expectedWeight=authority.data().subList(0,25).stream().map(member->member.position().fraction())
                    .reduce(java.math.BigDecimal.ZERO,java.math.BigDecimal::add);
            assertThat(partial.coverage().coveredWeight()).isEqualByComparingTo(expectedWeight);
            assertThat(partial.coverage().uncoveredWeight()).isEqualByComparingTo(java.math.BigDecimal.ONE.subtract(expectedWeight));
            var old=snapshots.persist(partial);
            assertThat(snapshots.read(old,MarketQaSupport.witnessedCut(progress),planned)).isNull();
            assertThat(snapshots.witness(old)).isTrue();
            assertThat(snapshots.persist(partial)).isEqualTo(old);

            var claim=progress.claim(second,Duration.ofSeconds(30));
            assertThat(progress.complete(second,claim,GmieOperationalFixture.receipt(second,claim,MarketQaSupport.witnessedCut(progress),List.of()))).isTrue();
            assertThat(progress.witness()).isOne();
            var fullCut=new CompanyIntelligence.Cut(GMIE_SYNTHETIC,market,MarketQaSupport.witnessedCut(progress),ForecastHorizon.M5);
            var full=assembler.assemble(fullCut,planned,Duration.ofMinutes(2));
            assertThat(full.coverage().directStates()).containsExactlyEntriesOf(java.util.Map.of("QUALIFIED",50));
            assertThat(full.coverage().sectorStates()).containsEntry("QUALIFIED",full.coverage().expectedSectors());
            assertThat(full.coverage().crossPlanSnapshotProven()).isFalse();
            assertThat(full.companies()).extracting(CompanyIntelligence.Company::company)
                    .containsExactlyElementsOf(authority.data().stream().map(ReferenceData.Member::companyId).toList());
            assertThat(full.coverage().uncoveredWeight()).isEqualByComparingTo("0");
            var next=snapshots.persist(full);
            assertThat(snapshots.witness(next)).isTrue();
            assertThat(snapshots.read(next,MarketQaSupport.witnessedCut(progress),planned).predecessor()).isEqualTo(old);
            assertThat(snapshots.read(old,MarketQaSupport.witnessedCut(progress),planned).state().coverage().directStates()).containsEntry("MISSING",25);

            var unsupported=assembler.assemble(new CompanyIntelligence.Cut(GMIE_SYNTHETIC,market,MarketQaSupport.witnessedCut(progress),ForecastHorizon.M30),
                    planned,Duration.ofMinutes(2));
            assertThat(unsupported.coverage().directStates()).containsEntry("UNSUPPORTED",50);
            assertThat(progress.revoke(first)).isTrue();
            assertThat(snapshots.read(next,MarketQaSupport.witnessedCut(progress),planned)).isNull();
            assertThat(progress.latest(first,5,market,MarketQaSupport.witnessedCut(progress),Duration.ofMinutes(2)).status()).isEqualTo("DENIED");
            var independent=assembler.assemble(new CompanyIntelligence.Cut(MARKET_ONLY,market,MarketQaSupport.witnessedCut(progress),ForecastHorizon.M60),
                    planned,Duration.ofMinutes(2));
            assertThat(independent.coverage().directStates()).containsEntry("MARKET_ONLY",50);
            assertThat(independent.plans()).isEmpty();
            progress.maintain();
            assertThat(fixture.jdbc.queryForObject("SELECT count(*) FROM "+fixture.table("gmie_fixture_assessment")+" WHERE plan_id=?",
                    Integer.class,first.plan().id())).isZero();
        }
    }
}
