package com.zerored.sentinel.reference;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.reference.importing.LocalReferenceImport;
import com.zerored.sentinel.reference.store.ReferenceReadStore;
import com.zerored.sentinel.reference.store.ReferenceWriteStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.zerored.sentinel.reference.FixtureArtifacts.*;
import static com.zerored.sentinel.reference.ImportOutcome.Disposition;
import static com.zerored.sentinel.reference.ImportOutcome.Stage;
import static com.zerored.sentinel.reference.ReferenceData.Scope;
import static com.zerored.sentinel.reference.ReferenceQuery.*;
import static org.assertj.core.api.Assertions.*;

class ReferencePostgresIT {
    private static final TestClock CLOCK = new TestClock(RECEIPT);
    private static final String READ_BEARER = UUID.randomUUID().toString() + UUID.randomUUID();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @TempDir Path files;
    private String schema;
    private ConfigurableApplicationContext process;
    private LocalReferenceImport importer;
    private ReferenceQueryService queries;
    private ReferenceReadStore reader;
    private JdbcTemplate jdbc;

    @BeforeEach
    void start() {
        CLOCK.set(RECEIPT);
        schema = "sentinel_it_" + UUID.randomUUID().toString().replace("-", "");
        startSameSchema();
    }

    private void startSameSchema() {
        startSameSchema(Map.of());
    }

    private void startSameSchema(Map<String, Object> settings) {
        process = startApplication(settings);
        importer = process.getBean(LocalReferenceImport.class);
        queries = process.getBean(ReferenceQueryService.class);
        reader = process.getBean(ReferenceReadStore.class);
        jdbc = process.getBean(JdbcTemplate.class);
    }

    private ConfigurableApplicationContext startApplication(Map<String, Object> settings) {
        String url = System.getenv("SENTINEL_IT_DB_URL");
        if (!ReferenceFormat.matches(url, "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{2,5}/sentinel_it_[a-f0-9]{12}")) {
            throw new IllegalStateException("Run PostgreSQL integration tests with scripts/verify-snt-01.ps1");
        }
        var properties = new HashMap<>(Map.<String, Object>of(
                "spring.datasource.url", url,
                "spring.datasource.username", System.getenv("SENTINEL_IT_DB_USER"),
                "spring.datasource.password", System.getenv("SENTINEL_IT_DB_PASSWORD"),
                "sentinel.storage.database", url.substring(url.lastIndexOf('/') + 1),
                "sentinel.storage.schema", schema,
                "sentinel.installation-id", "sentinel-it",
                "sentinel.imports.root", files.toString(),
                "sentinel.access.read-bearer", READ_BEARER,
                "server.address", "127.0.0.1",
                "server.port", 0));
        properties.putAll(settings);
        var application = new SpringApplication(SentinelApplication.class, ClockConfiguration.class);
        application.setAdditionalProfiles("integration");
        application.addInitializers(ctx -> ctx.getEnvironment().getPropertySources()
                .addFirst(new MapPropertySource("isolated-sentinel-test", properties)));
        return application.run();
    }

    @AfterEach
    void stop() {
        if (process != null) process.close();
    }

    @Test
    void realMigrationRestartAndReadOnlyHttpContract() throws Exception {
        assertThat(call("/actuator/health/liveness", "GET", null).statusCode()).isEqualTo(200);
        assertThat(call("/actuator/health/readiness", "GET", null).statusCode()).isEqualTo(200);
        assertThat(call("/api/v1/reference/universe", "GET", null).statusCode()).isEqualTo(401);
        assertThat(call("/api/v1/reference/universe", "GET", "wrong").statusCode()).isEqualTo(401);
        assertThat(call("/actuator/metrics", "GET", null).statusCode()).isEqualTo(401);
        assertThat(call("/api/v1/reference/universe?scope=SYNTHETIC", "POST", READ_BEARER).statusCode()).isEqualTo(405);
        assertThat(body("/api/v1/reference/universe?scope=SYNTHETIC").path("status").asString()).isEqualTo("MISSING");

        var reference = admitFixture();
        assertThat(reference.knownAt()).isEqualTo(RECEIPT);
        assertThat(queries.universe(cut(EFFECTIVE, RECEIPT)).status()).isEqualTo(Status.MISSING);
        CLOCK.advanceMicros(2);
        var beforeRestart = queries.universe(cut(EFFECTIVE, RECEIPT.plus(1, ChronoUnit.MICROS)));
        assertThat(beforeRestart.data()).hasSize(50);
        assertThat(beforeRestart.qualification()).isEqualTo(Qualification.SYNTHETIC_FIXTURE);
        assertThat(beforeRestart.membership().weights().coverage().reportedSum()).isEqualByComparingTo("1");
        assertThat(beforeRestart.membership().weights().coverage().missingCount()).isZero();

        process.close();
        startSameSchema();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema
                + ".flyway_schema_history WHERE version IN ('1','2') AND success", Integer.class)).isEqualTo(2);
        assertThat(queries.universe(cut(EFFECTIVE, RECEIPT.plus(1, ChronoUnit.MICROS)))).isEqualTo(beforeRestart);

        String suffix = "?scope=SYNTHETIC&effectiveAt=" + URLEncoder.encode("2026-12-14T09:15:00+05:30", StandardCharsets.UTF_8);
        var envelope = body("/api/v1/reference/universe" + suffix);
        assertThat(envelope.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(envelope.path("cut").path("effectiveAt").asString()).isEqualTo(EFFECTIVE.toString());
        assertThat(envelope.path("status").asString()).isEqualTo("AVAILABLE");
        assertThat(envelope.path("qualification").asString()).isEqualTo("SYNTHETIC_FIXTURE");
        assertThat(envelope.path("provenance").path("sha256").asString()).isEqualTo(FIXTURE_SHA256);
        assertThat(envelope.path("data").size()).isEqualTo(50);
        var member = envelope.path("data").get(0);
        assertThat(body("/api/v1/reference/companies/" + member.path("companyId").asString() + suffix).path("data")).isEqualTo(member);
        assertThat(body("/api/v1/reference/issuers/" + member.path("issuerId").asString() + suffix).path("data")).isEqualTo(member);
        assertThat(body("/api/v1/reference/securities/" + member.path("securityId").asString() + suffix).path("data")).isEqualTo(member);
        assertThat(body("/api/v1/reference/securities" + suffix + "&isin=" + member.path("isin").asString()).path("data")).isEqualTo(member);
        assertThat(body("/api/v1/reference/sectors/fixture-finance" + suffix).path("data").path("members").size()).isEqualTo(17);
        var listing = member.path("primaryListing");
        assertThat(body("/api/v1/reference/listings/" + listing.path("id").asString() + suffix).path("data").path("member")).isEqualTo(member);
        assertThat(body("/api/v1/reference/mappings" + suffix + "&provider=UNKNOWN&token=FIXTURE-0001").path("status").asString())
                .isEqualTo("UNSUPPORTED");
        assertThat(body("/api/v1/reference/universe").path("status").asString()).isEqualTo("UNQUALIFIED");
        assertThat(body("/api/v1/reference/universe").path("data").isNull()).isTrue();
        assertThat(call("/api/v1/reference/universe?scope=SYNTHETIC&knownBefore=2026-12-18T04:00:00.0000001Z",
                "GET", READ_BEARER).statusCode()).isEqualTo(400);
        assertThat(call("/api/v1/reference/universe?scope=invalid", "GET", READ_BEARER).statusCode()).isEqualTo(400);
        assertThat(call("/actuator/metrics/sentinel.reference.queries", "GET", READ_BEARER).statusCode()).isEqualTo(200);
    }

    @Test
    void effectiveAndKnowledgeCutsHandleRenameReplacementAndBrokerTokenReuse() throws Exception {
        var baseline = admitFixture();
        CLOCK.advanceMicros(200);
        var original = toArtifact(original()).slices().getFirst();
        var first = original.members().get(0);
        var second = original.members().get(1);
        var removed = original.members().get(2);

        var input = next("fixture-v2", "fixture-v1");
        var prior = slice(input);
        var replacement = prior.deepCopy();
        prior.put("effectiveTo", REBALANCE.toString());
        replacement.put("effectiveFrom", REBALANCE.toString());
        array(input, "slices").add(replacement);
        primary(member(replacement, 0)).put("symbol", "SNTREN01");
        array(primary(member(replacement, 0)), "aliases").add("SNTFIX01");
        ((ObjectNode) array(primary(member(replacement, 1)), "mappings").get(0)).put("token", "FIXTURE-NEW-02");
        var added = member(replacement, 2);
        UUID addedCompany = UUID.randomUUID();
        added.put("companyId", addedCompany.toString()).put("issuerId", UUID.randomUUID().toString())
                .put("securityId", UUID.randomUUID().toString()).put("isin", "ZZ0000000990")
                .put("companyName", "Synthetic Replacement").put("issuerName", "Synthetic New Issuer");
        primary(added).put("id", UUID.randomUUID().toString()).put("symbol", "SNTNEW03");

        var accepted = importNode("rebalance.json", input);
        assertThat(accepted.disposition()).describedAs("fixture rebalance validation: %s", accepted.issues())
                .isEqualTo(Disposition.ACCEPTED);
        CLOCK.advanceMicros(20);
        var exactKnown = cut(REBALANCE, accepted.knownAt());
        var afterKnown = cut(REBALANCE, accepted.knownAt().plus(1, ChronoUnit.MICROS));
        var beforeEffective = cut(REBALANCE.minus(1, ChronoUnit.MICROS), afterKnown.knownBefore());
        assertThat(queries.universe(exactKnown).provenance().editionId()).isEqualTo(baseline.editionId());
        assertThat(queries.mapping(exactKnown, "KITE", "FIXTURE-0003").data().member().companyId()).isEqualTo(removed.companyId());
        assertThat(queries.universe(beforeEffective).data()).contains(removed);
        assertThat(queries.universe(afterKnown).data()).hasSize(50);
        assertThat(queries.mapping(afterKnown, "KITE", "FIXTURE-0003").data().member().companyId()).isEqualTo(addedCompany);
        assertThat(queries.member(afterKnown, ReferenceReadStore.Identity.COMPANY, removed.companyId()).status())
                .isEqualTo(Status.MISSING);
        assertThat(queries.symbol(afterKnown, "NSE","CASH","EQ","SNTFIX01").data().member().companyId()).isEqualTo(first.companyId());
        assertThat(queries.mapping(afterKnown, "KITE", "FIXTURE-0002").status()).isEqualTo(Status.MISSING);
        assertThat(queries.mapping(afterKnown, "KITE", "FIXTURE-NEW-02").data().member().companyId()).isEqualTo(second.companyId());
        assertThat(queries.lineage(afterKnown, 10).data()).extracting(Provenance::editionId)
                .containsExactly(accepted.editionId(), baseline.editionId());
    }

    @Test
    void lateCorporateCorrectionPreservesExactEarlierViewAndMissingHistoryRejects() throws Exception {
        admitFixture();
        CLOCK.advanceMicros(100);
        var input = next("fixture-v2", "fixture-v1");
        var actions = array(input, "actions");
        actions.add(((ObjectNode) actions.get(0)).deepCopy().put("revision", 2).put("predecessorRevision", 1)
                .put("status", "WITHDRAWN").put("publishedThrough", "2026-12-15T00:00:00Z"));
        var corrected = importNode("withdrawal.json", input);
        assertThat(corrected.disposition()).isEqualTo(Disposition.ACCEPTED);
        CLOCK.advanceMicros(1);
        assertThat(queries.actions(cut(EFFECTIVE, corrected.knownAt()), null).data())
                .extracting(ReferenceData.CorporateAction::status).containsExactly(ReferenceData.ActionStatus.ANNOUNCED);
        assertThat(queries.actions(current(), null).data()).extracting(ReferenceData.CorporateAction::status)
                .containsExactly(ReferenceData.ActionStatus.ANNOUNCED, ReferenceData.ActionStatus.WITHDRAWN);

        var reduced = next("fixture-incomplete", "fixture-v2");
        slice(reduced).put("effectiveFrom", "2026-12-17T03:45:00Z");
        var rejected = importNode("removed-history.json", reduced);
        assertThat(rejected.issues()).extracting(ReferenceValidator.Issue::code).contains("EFFECTIVE_HISTORY_REMOVED");
        var rewritten = next("fixture-rewrite", "fixture-v2");
        ((ObjectNode) array(rewritten, "actions").get(0)).put("evidence", "rewritten-action");
        assertThat(importNode("rewritten-action.json", rewritten).issues()).extracting(ReferenceValidator.Issue::code)
                .contains("CORPORATE_ACTION_HISTORY_REWRITTEN");
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(corrected.editionId());
    }

    @Test
    void rejectsMalformedChecksumTraversalAndPartialMembershipWhileKeepingLastValid() throws Exception {
        var good = admitFixture();
        CLOCK.advanceMicros(100);
        var incorrect = importer.run("synthetic.json", "0".repeat(64));
        assertThat(incorrect.issues()).extracting(ReferenceValidator.Issue::code).contains("CHECKSUM_MISMATCH");
        assertThat(reader.audit(incorrect.attemptId()).orElseThrow().actualSha256()).isEqualTo(FIXTURE_SHA256);
        var escaped = importer.run("../synthetic.json", FIXTURE_SHA256);
        assertThat(escaped.disposition()).isEqualTo(Disposition.REJECTED);
        assertThat(reader.audit(escaped.attemptId()).orElseThrow().artifactName()).isNull();
        byte[] broken = "{\"schemaVersion\":1,".getBytes(StandardCharsets.UTF_8);
        Files.write(files.resolve("malformed.json"), broken);
        assertThat(importer.run("malformed.json", digest(broken)).issues()).extracting(ReferenceValidator.Issue::code)
                .contains("INVALID_JSON_SCHEMA");
        var missing = next("fixture-incomplete", "fixture-v1");
        array(slice(missing), "members").remove(49);
        var rejected = importNode("missing.json", missing);
        assertThat(rejected.submittedRecords()).isEqualTo(50);
        assertThat(rejected.rejectedRecords()).isEqualTo(rejected.submittedRecords());
        assertThat(reader.audit(incorrect.attemptId()).orElseThrow().rejectedRecords()).isZero();
        assertThat(reader.audit(rejected.attemptId()).orElseThrow().transitions()).extracting(ImportOutcome.Transition::stage)
                .containsExactly(Stage.STAGED, Stage.REJECTED);
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(good.editionId());
    }

    @Test
    void exactReplayIsStableAndConflictingRevisionIsVisibleOnlyAfterItsAuditCut() throws Exception {
        var initial = admitFixture();
        CLOCK.advanceMicros(200);
        var repeated = importer.run("synthetic.json", FIXTURE_SHA256);
        assertThat(repeated.disposition()).isEqualTo(Disposition.ALREADY_ACCEPTED);
        assertThat(repeated.editionId()).isEqualTo(initial.editionId());
        assertThat(repeated.knownAt()).isEqualTo(initial.knownAt());
        var altered = original();
        member(slice(altered), 7).put("companyName", "Fixture collision");
        Instant conflictTime = CLOCK.instant();
        var conflict = importNode("conflict.json", altered);
        assertThat(conflict.disposition()).isEqualTo(Disposition.REJECTED);
        assertThat(conflict.issues()).extracting(ReferenceValidator.Issue::code).containsExactly("SOURCE_VERSION_CONFLICT");
        assertThat(conflict.rejectedRecords()).isEqualTo(51);
        CLOCK.advanceMicros(1);
        assertThat(queries.universe(cut(EFFECTIVE, conflictTime)).status()).isEqualTo(Status.AVAILABLE);
        var current = queries.universe(current());
        assertThat(current.status()).isEqualTo(Status.CONFLICTING);
        assertThat(current.provenance().editionId()).isEqualTo(initial.editionId());
        assertThat(current.data()).hasSize(50);
    }

    @Test
    void rollsBackPartialSqlBatchAndExactRetryCommits() throws Exception {
        var initial = admitFixture();
        CLOCK.advanceMicros(100);
        var candidate = next("fixture-retry", "fixture-v1");
        var candidateFile = file(files, "retry.json", candidate);
        var sha = digest(Files.readAllBytes(candidateFile));
        jdbc.execute("ALTER TABLE " + schema + ".reference_action ADD CONSTRAINT snt01_injected_failure CHECK (false) NOT VALID");
        var failed = importer.run("retry.json", sha);
        assertThat(failed.disposition()).isEqualTo(Disposition.RETRY_REQUIRED);
        assertThat(reader.audit(failed.attemptId()).orElseThrow().stage()).isEqualTo(Stage.VALIDATED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".reference_edition", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".reference_member", Integer.class)).isEqualTo(50);
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(initial.editionId());
        jdbc.execute("ALTER TABLE " + schema + ".reference_action DROP CONSTRAINT snt01_injected_failure");
        var result = importer.run("retry.json", sha);
        CLOCK.advanceMicros(1);
        assertThat(result.disposition()).isEqualTo(Disposition.ACCEPTED);
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(result.editionId());
    }

    @Test
    void unpublishedCommitSurvivesRestartAndReplayAssignsANewKnowledgeBoundary() throws Exception {
        var initial = admitFixture();
        CLOCK.advanceMicros(50);
        var candidate = next("fixture-interrupted", "fixture-v1");
        var artifact = toArtifact(candidate);
        var path = file(files, "interrupted.json", candidate);
        String sha = digest(Files.readAllBytes(path));
        var id = UUID.randomUUID();
        var writer = process.getBean(ReferenceWriteStore.class);
        writer.stage(id, "interrupted.json", sha, sha, CLOCK.instant());
        var report = process.getBean(ReferenceValidator.class).validate(artifact, sha, CLOCK.instant());
        assertThat(report.valid()).isTrue();
        writer.validated(id, artifact.manifest(), report);
        var prepared = writer.prepare(id, artifact, sha, CLOCK.instant());
        assertThat(reader.audit(id).orElseThrow().stage()).isEqualTo(Stage.PENDING_VISIBILITY);
        CLOCK.advanceMicros(50);
        var unwitnessedAt = CLOCK.instant();
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(initial.editionId());
        process.close();
        startSameSchema();
        CLOCK.advanceMicros(50);
        var recovered = importer.run("interrupted.json", sha);
        assertThat(recovered.disposition()).isEqualTo(Disposition.RECOVERED);
        assertThat(recovered.editionId()).isEqualTo(prepared.edition().id());
        assertThat(recovered.knownAt()).isAfter(unwitnessedAt);
        CLOCK.advanceMicros(1);
        assertThat(queries.universe(cut(EFFECTIVE, unwitnessedAt)).provenance().editionId()).isEqualTo(initial.editionId());
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(recovered.editionId());
        assertThat(reader.audit(id).orElseThrow().transitions()).extracting(ImportOutcome.Transition::stage)
                .containsExactly(Stage.STAGED, Stage.VALIDATED, Stage.PENDING_VISIBILITY, Stage.ACCEPTED);
    }

    @Test
    void concurrentCompetingImportsSerializeAndReadersSeeOneWholeEdition() throws Exception {
        var original = admitFixture();
        CLOCK.advanceMicros(200);
        Cut pinned = current();
        var left = file(files, "left.json", next("fixture-left", "fixture-v1"));
        var right = file(files, "right.json", next("fixture-right", "fixture-v1"));
        String leftHash = digest(Files.readAllBytes(left));
        String rightHash = digest(Files.readAllBytes(right));
        var gate = new CountDownLatch(1);
        try (var tasks = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = tasks.submit(() -> { gate.await(); return importer.run("left.json", leftHash); });
            var second = tasks.submit(() -> { gate.await(); return importer.run("right.json", rightHash); });
            var readings = tasks.submit(() -> {
                gate.await();
                for (int i = 0; i < 25; i++) {
                    var snapshot = queries.universe(pinned);
                    assertThat(snapshot.provenance().editionId()).isEqualTo(original.editionId());
                    assertThat(snapshot.data()).hasSize(50);
                }
                return true;
            });
            gate.countDown();
            var outcomes = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertThat(readings.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(outcomes).extracting(ImportOutcome::disposition)
                    .containsExactlyInAnyOrder(Disposition.ACCEPTED, Disposition.REJECTED);
        }
        CLOCK.advanceMicros(10);
        assertThat(queries.universe(current()).data()).hasSize(50);
        assertThat(queries.lineage(current(), 10).data()).hasSize(2);
    }

    @Test
    void weightFreshnessAndCanonicalIdentityContinuityConstrainSelection() throws Exception {
        var initial = admitFixture();
        CLOCK.advanceMicros(500);
        var candidate = next("fixture-remapped", "fixture-v1");
        member(slice(candidate), 1).put("issuerId", UUID.randomUUID().toString());
        var result = importNode("remap.json", candidate);
        assertThat(result.issues()).extracting(ReferenceValidator.Issue::code).contains("CANONICAL_BINDING_CHANGED");
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(initial.editionId());

        CLOCK.set(Instant.parse("2026-12-22T04:00:00Z"));
        assertThat(queries.universe(current()).status()).isEqualTo(Status.AVAILABLE);
        assertThat(queries.universe(current()).membership().weights().status()).isEqualTo(Status.STALE);
        assertThat(queries.weights(current()).status()).isEqualTo(Status.STALE);
    }

    @Test
    void measuresReferenceQueryAndTransactionCostOnTheIsolatedFixture() throws Exception {
        long start = System.nanoTime();
        var initial = admitFixture();
        long importMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        CLOCK.advanceMicros(100);
        var cut = current();
        var baseline = queries.universe(cut);
        assertThat(baseline.provenance().editionId()).isEqualTo(initial.editionId());
        long[] timings = new long[120];
        for (int i = 0; i < timings.length; i++) {
            long now = System.nanoTime();
            assertThat(queries.mapping(cut, "KITE", "FIXTURE-0001").status()).isEqualTo(Status.AVAILABLE);
            assertThat(queries.weights(cut).data().weights()).hasSize(50);
            timings[i] = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - now);
        }
        Arrays.sort(timings);
        long bytes = jdbc.queryForObject("""
                SELECT COALESCE(SUM(pg_total_relation_size(oid)),0) FROM pg_class
                WHERE relnamespace=?::regnamespace AND relkind='r'
                """, Long.class, schema);
        var indexes = jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname=?", String.class, schema);
        assertThat(indexes).contains("reference_member_pkey", "reference_token_pkey", "reference_edition_as_of",
                "reference_slice_edition_id_effective_from_key", "reference_member_sector");
        var plan = jdbc.queryForList("EXPLAIN SELECT listing_id FROM " + schema
                + ".reference_token WHERE slice_id=1 AND provider='KITE' AND provider_token='FIXTURE-0001'", String.class);
        System.out.printf("Reference probe importMs=%d pairedMappingAndWeightsP50us=%d p95us=%d relationBytes=%d n=%d%n",
                importMillis, timings[59], timings[113], bytes, timings.length);
        System.out.println("Token lookup plan: " + String.join(" | ", plan));
    }

    @Test
    void refusesWrongDatabaseBeforeMigration() {
        var candidateSchema = schema + "f";
        assertThatThrownBy(() -> {
            try (var ignored = startApplication(Map.of("sentinel.storage.database", "sentinel_unexpected",
                    "sentinel.storage.schema", candidateSchema))) {
                fail("Startup must reject a mismatched database");
            }
        }).hasStackTraceContaining("must match sentinel.storage.database before Sentinel can migrate");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_namespace WHERE nspname=?", Integer.class, candidateSchema))
                .isZero();
    }

    @Test
    void reconstructsSuspensionAndSameIssuerSecuritySuccessionAcrossThreeSlices() throws Exception {
        admitFixture();
        CLOCK.advanceMicros(200);
        var input = next("fixture-security-succession", "fixture-v1");
        var before = slice(input);
        var suspended = before.deepCopy();
        var relisted = before.deepCopy();
        var resumeAt = REBALANCE.plus(1, ChronoUnit.DAYS);
        before.put("effectiveTo", REBALANCE.toString());
        suspended.put("effectiveFrom", REBALANCE.toString()).put("effectiveTo", resumeAt.toString());
        primary(member(suspended, 1)).put("status", "SUSPENDED");
        relisted.put("effectiveFrom", resumeAt.toString());
        var after = member(relisted, 1);
        UUID newSecurity = UUID.randomUUID(), newListing = UUID.randomUUID();
        after.put("securityId", newSecurity.toString()).put("isin", "ZZ0000000990");
        primary(after).put("id", newListing.toString());
        array(input, "slices").add(suspended).add(relisted);
        var original = toArtifact(input).slices().getFirst().members().get(1);
        var outcome = importNode("same-issuer-relisting.json", input);
        assertThat(outcome.disposition()).isEqualTo(Disposition.ACCEPTED);
        CLOCK.advanceMicros(1);
        Instant at = CLOCK.instant();
        assertThat(queries.mapping(cut(REBALANCE.minus(1, ChronoUnit.MICROS), at), "KITE", "FIXTURE-0002")
                .data().member().securityId()).isEqualTo(original.securityId());
        assertThat(queries.mapping(cut(REBALANCE, at), "KITE", "FIXTURE-0002").reason()).isEqualTo("LISTING_SUSPENDED");
        var switched = queries.mapping(cut(resumeAt, at), "KITE", "FIXTURE-0002");
        assertThat(switched.status()).isEqualTo(Status.AVAILABLE);
        assertThat(switched.data().listingId()).isEqualTo(newListing);
        assertThat(switched.data().member().securityId()).isEqualTo(newSecurity);
        assertThat(switched.data().member().issuerId()).isEqualTo(original.issuerId());
        assertThat(switched.data().member().companyId()).isEqualTo(original.companyId());
        assertThat(queries.member(cut(resumeAt, at), ReferenceReadStore.Identity.ISIN, original.isin()).status())
                .isEqualTo(Status.MISSING);
    }

    @Test
    void persistsRoundedPartialWeightsUsingTheOriginalDenominator() throws Exception {
        admitFixture();
        CLOCK.advanceMicros(100);
        var input = next("fixture-partial", "fixture-v1");
        var slice = slice(input);
        ((ObjectNode) slice.get("weights")).put("basis", "ROUNDED_PUBLISHED").put("precision", 4)
                .put("completeness", "PARTIAL").remove("divisor");
        ((ObjectNode) member(slice, 0).get("position")).remove("fraction");
        assertThat(importNode("rounded-partial.json", input).disposition()).isEqualTo(Disposition.ACCEPTED);
        CLOCK.advanceMicros(1);
        var weights = queries.weights(current());
        assertThat(weights.status()).isEqualTo(Status.PARTIAL);
        assertThat(weights.data().weights()).hasSize(50);
        var coverage = weights.data().coverage();
        assertThat(coverage.missingCount()).isOne();
        assertThat(coverage.reportedSum()).isEqualByComparingTo("0.99");
        assertThat(coverage.uncoveredWeight()).isNull();
        assertThat(coverage.uncoveredLower()).isEqualByComparingTo("0.00755");
        assertThat(coverage.uncoveredUpper()).isEqualByComparingTo("0.01245");
    }

    @Test
    void canReplaceExpiredUnwitnessedCandidateWithoutAdoptingItsIdentifiers() throws Exception {
        var initial = admitFixture();
        String expiry = "sentinel.reference.sources.demo-fixture.expires-at";
        process.close();
        startSameSchema(Map.of(expiry, RECEIPT.plus(150, ChronoUnit.MICROS).toString()));
        CLOCK.advanceMicros(100);
        var input = next("fixture-expiring", "fixture-v1");
        String firstCandidateCompany = UUID.randomUUID().toString();
        member(slice(input), 1).put("companyId", firstCandidateCompany);
        var artifact = toArtifact(input);
        var path = file(files, "expiring.json", input);
        String sha = digest(Files.readAllBytes(path));
        var id = UUID.randomUUID();
        var writer = process.getBean(ReferenceWriteStore.class);
        writer.stage(id, "expiring.json", sha, sha, CLOCK.instant());
        var report = process.getBean(ReferenceValidator.class).validate(artifact, sha, CLOCK.instant());
        assertThat(report.valid()).isTrue();
        writer.validated(id, artifact.manifest(), report);
        var pending = writer.prepare(id, artifact, sha, CLOCK.instant());
        assertThat(queries.universe(current()).provenance().editionId()).isEqualTo(initial.editionId());

        CLOCK.advanceMicros(50);
        assertThat(queries.universe(current()).reason()).isEqualTo("SOURCE_RIGHTS_UNAVAILABLE");
        process.close();
        startSameSchema(Map.of(expiry, RECEIPT.plus(500, ChronoUnit.MICROS).toString()));
        var successor = next("fixture-authorized-new", "fixture-v1");
        // The abandoned candidate's definition may never reserve a permanent ID.
        member(slice(successor), 2).put("companyId", firstCandidateCompany);
        var result = importNode("authorized-new.json", successor);
        CLOCK.advanceMicros(1);
        assertThat(result.disposition()).describedAs("new candidate issues: %s", result.issues()).isEqualTo(Disposition.ACCEPTED);
        assertThat(queries.lineage(current(), 10).data()).extracting(Provenance::editionId)
                .containsExactly(result.editionId(), initial.editionId()).doesNotContain(pending.edition().id());
        var audit = reader.audit(id).orElseThrow();
        assertThat(audit.stage()).isEqualTo(Stage.REJECTED);
        assertThat(audit.rejectedRecords()).isEqualTo(51);
    }

    private ImportOutcome admitFixture() throws Exception {
        Files.write(files.resolve("synthetic.json"), originalBytes());
        var result = importer.run("synthetic.json", FIXTURE_SHA256);
        assertThat(result.disposition()).describedAs("fixture issues: %s", result.issues()).isEqualTo(Disposition.ACCEPTED);
        assertThat(result.submittedRecords()).isEqualTo(51);
        assertThat(result.rejectedRecords()).isZero();
        return result;
    }

    private ImportOutcome importNode(String name, ObjectNode input) throws Exception {
        var path = file(files, name, input);
        return importer.run(name, digest(Files.readAllBytes(path)));
    }

    private JsonNode body(String path) throws Exception {
        var response = call(path, "GET", READ_BEARER);
        assertThat(response.statusCode()).describedAs(path).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> call(String path, String method, String bearer) throws Exception {
        int port = ((ServletWebServerApplicationContext) process).getWebServer().getPort();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Cut current() {
        return cut(EFFECTIVE, CLOCK.instant());
    }

    private static Cut cut(Instant effective, Instant known) {
        return new Cut(Scope.SYNTHETIC, effective, known);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean @Primary Clock isolatedClock() { return CLOCK; }
    }

    static class TestClock extends Clock {
        private final AtomicReference<Instant> time;

        TestClock(Instant initial) { time = new AtomicReference<>(initial); }
        void set(Instant value) { time.set(value); }
        void advanceMicros(long amount) { time.updateAndGet(value -> value.plus(amount, ChronoUnit.MICROS)); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return time.get(); }
    }
}
