package com.zerored.sentinel.reference.store;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceConflict;
import com.zerored.sentinel.reference.ReferenceEdition;
import com.zerored.sentinel.reference.ReferencePolicy;
import com.zerored.sentinel.reference.ReferenceValidator;
import com.zerored.sentinel.reference.WeightMath;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.zerored.sentinel.reference.ImportOutcome.Disposition;
import com.zerored.sentinel.reference.ImportOutcome.Stage;
import static com.zerored.sentinel.reference.ReferenceData.*;
import static com.zerored.sentinel.reference.ReferenceFormat.ceiling;
import static com.zerored.sentinel.reference.ReferenceValidator.IdentityKey;
import static com.zerored.sentinel.reference.store.ReferenceRows.*;

@Repository
@DependsOnDatabaseInitialization
public class ReferenceWriteStore {
    public record Prepared(ReferenceEdition edition, boolean existing) {}
    public record Witness(ReferenceEdition edition, Disposition disposition) {}
    private record Interval(Instant from, Instant to) {}
    private record ActionKey(UUID id, int revision) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final SentinelSettings settings;
    private final Clock clock;
    private final ReferencePolicy policy;
    private final String schema;

    public ReferenceWriteStore(JdbcTemplate jdbc, PlatformTransactionManager manager, SentinelSettings settings,
                               Clock clock, ReferencePolicy policy) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.clock = clock;
        this.policy = policy;
        this.schema = settings.storage().schema() + ".";
        transaction = new TransactionTemplate(manager);
        transaction.setTimeout(Math.toIntExact(settings.imports().transactionTimeout().toSeconds()));
    }

    @PostConstruct
    void bindInstallation() {
        String database = jdbc.queryForObject("SELECT current_database()", String.class);
        if (!settings.storage().database().equals(database)) {
            throw new IllegalStateException("The Sentinel application datasource does not match sentinel.storage.database");
        }
        jdbc.update("INSERT INTO " + schema + """
                sentinel_installation(singleton,installation_id) VALUES (true,?) ON CONFLICT DO NOTHING
                """, settings.installationId());
        String installed = jdbc.queryForObject("SELECT installation_id FROM " + schema
                + "sentinel_installation WHERE singleton", String.class);
        if (!settings.installationId().equals(installed)) {
            throw new IllegalStateException("The Sentinel schema is owned by a different installation");
        }
    }

    public void stage(UUID attempt, String filename, String expected, String actual, Instant received) {
        transact(() -> {
            jdbc.update("INSERT INTO " + schema + """
                    reference_import(id,artifact_name,expected_sha256,actual_sha256,received_at,stage)
                    VALUES (?,?,?,?,?,'STAGED')
                    """, attempt, filename, expected, actual, sql(received));
            transition(attempt, Stage.STAGED, received, null);
            return true;
        });
    }

    public void validated(UUID attempt, Manifest manifest, ReferenceValidator.Report report) {
        transact(() -> {
            updateAttempt(attempt, Stage.VALIDATED, manifest, report, null, null);
            return true;
        });
    }

    public void reject(UUID attempt, Manifest manifest, ReferenceValidator.Report report, String reason, UUID relatedEdition) {
        transact(() -> {
            updateAttempt(attempt, Stage.REJECTED, manifest, report, reason, relatedEdition);
            return true;
        });
    }

    public Prepared prepare(UUID attempt, Artifact artifact, String digest, Instant received) {
        return transact(() -> {
            var manifest = artifact.manifest();
            lockScope(manifest);
            var sameVersion = jdbc.query("SELECT " + EDITION + " FROM " + schema + """
                    reference_edition WHERE index_id=? AND scope=? AND source_version=?
                    """, ReferenceRows::edition, manifest.indexId(), manifest.scope().name(), manifest.sourceVersion());
            if (!sameVersion.isEmpty()) {
                var held = sameVersion.getFirst();
                if (!held.sha256().equals(digest)) throw conflict("SOURCE_VERSION_CONFLICT", held);
                if (held.abandonedAt() != null) throw conflict("CANDIDATE_ABANDONED", held);
                if (held.knownAt() == null) {
                    updateAttempt(attempt, Stage.PENDING_VISIBILITY, manifest, null, null, held.id());
                }
                return new Prepared(held, true);
            }

            var prior = latest(manifest);
            if (prior != null && prior.knownAt() == null) {
                Instant at = ceiling(clock);
                if (entitled(prior, at)) throw conflict("PENDING_EDITION_REQUIRES_REPLAY", prior);
                abandonPending(prior, at);
                prior = latest(manifest);
            }
            if (!Objects.equals(manifest.predecessorVersion(), prior == null ? null : prior.manifest().sourceVersion())) {
                throw conflict("PREDECESSOR_MISMATCH", prior);
            }
            if (prior != null) preserveHistory(prior, artifact);
            newIdentityBindings(artifact);
            long next = jdbc.queryForObject("SELECT COALESCE(max(generation),0)+1 FROM " + schema
                    + "reference_edition WHERE index_id=? AND scope=?", Long.class, manifest.indexId(), manifest.scope().name());
            UUID id = UUID.nameUUIDFromBytes((settings.installationId() + "/" + manifest.indexId() + "/"
                    + manifest.scope().name() + "/" + digest).getBytes(StandardCharsets.UTF_8));
            Instant expiry = settings.reference().sources().get(manifest.sourceId()).expiresAt();
            jdbc.update("INSERT INTO " + schema + """
                    reference_edition(id,index_id,scope,source_version,generation,predecessor_id,import_id,
                    sha256,received_at,approved_until,manifest) VALUES (?,?,?,?,?,?,?,?,?,?,?::jsonb)
                    """, id, manifest.indexId(), manifest.scope().name(), manifest.sourceVersion(), next,
                    prior == null ? null : prior.id(), attempt, digest, sql(received), sql(expiry), json(manifest));
            for (var slice : artifact.slices()) insertSlice(id, slice);
            jdbc.batchUpdate("INSERT INTO " + schema + """
                    reference_action(edition_id,action_id,revision,security_id,effective_at,body) VALUES (?,?,?,?,?,?::jsonb)
                    """, artifact.actions().stream().map(action -> new Object[]{id, action.id(), action.revision(),
                            action.securityId(), sql(action.effectiveAt()), json(action)}).toList());
            updateAttempt(attempt, Stage.PENDING_VISIBILITY, manifest, null, null, id);
            return new Prepared(new ReferenceEdition(id, next, prior == null ? null : prior.id(), attempt,
                    digest, received, null, expiry, null, manifest), false);
        });
    }

    /** Entered after the data transaction returns. Earlier cuts cannot see an unwitnessed edition. */
    public Witness witness(UUID attempt, Prepared prepared, Artifact artifact) {
        return transact(() -> {
            var manifest = prepared.edition().manifest();
            lockScope(manifest);
            var selected = load(prepared.edition().id());
            Instant witness = ceiling(clock);
            boolean alreadyVisible = selected.knownAt() != null;
            if (!alreadyVisible) {
                if (selected.predecessorId() != null) {
                    var previous = load(selected.predecessorId());
                    if (!witness.isAfter(previous.knownAt())) witness = previous.knownAt().plus(1, ChronoUnit.MICROS);
                }
                if (witness.isBefore(selected.receivedAt())) witness = selected.receivedAt();
            }
            if (selected.abandonedAt() != null || !entitled(selected, witness)) {
                if (selected.knownAt() == null && selected.abandonedAt() == null) {
                    abandonPending(selected, witness);
                    selected = load(selected.id());
                }
                if (!attempt.equals(selected.originatingImportId()) || selected.knownAt() != null) {
                    rejectAtWitness(attempt, selected);
                }
                return new Witness(selected, Disposition.REJECTED);
            }
            if (!alreadyVisible) {
                jdbc.batchUpdate("INSERT INTO " + schema + """
                        reference_identity(index_id,scope,identity_kind,canonical_id,binding) VALUES (?,?,?,?,?)
                        """, newIdentityBindings(artifact));
                jdbc.update("UPDATE " + schema + "reference_edition SET known_at=? WHERE id=?", sql(witness), selected.id());
                updateAttempt(selected.originatingImportId(), Stage.ACCEPTED, manifest, null, "ACCEPTED", selected.id());
                selected = load(selected.id());
            }
            if (!attempt.equals(selected.originatingImportId())) {
                updateAttempt(attempt, Stage.ACCEPTED, manifest, null,
                        alreadyVisible ? "ALREADY_ACCEPTED" : "RECOVERED", selected.id());
            }
            var disposition = alreadyVisible ? Disposition.ALREADY_ACCEPTED
                    : prepared.existing() ? Disposition.RECOVERED : Disposition.ACCEPTED;
            return new Witness(selected, disposition);
        });
    }

    private boolean entitled(ReferenceEdition edition, Instant at) {
        return policy.allows(edition.manifest(), edition.sha256(), at)
                && (edition.approvedUntil() == null || at.isBefore(edition.approvedUntil()));
    }

    private void abandonPending(ReferenceEdition edition, Instant at) {
        jdbc.update("UPDATE " + schema + "reference_edition SET abandoned_at=? WHERE id=?", sql(at), edition.id());
        rejectAtWitness(edition.originatingImportId(), edition);
    }

    private void rejectAtWitness(UUID attempt, ReferenceEdition edition) {
        int count = jdbc.queryForObject("SELECT COALESCE(submitted_records,0) FROM " + schema
                + "reference_import WHERE id=?", Integer.class, attempt);
        String code = "SOURCE_UNAPPROVED_AT_WITNESS";
        updateAttempt(attempt, Stage.REJECTED, edition.manifest(),
                new ReferenceValidator.Report(count, count, 1, List.of(new ReferenceValidator.Issue("manifest", code))),
                code, edition.id());
    }

    private void preserveHistory(ReferenceEdition previous, Artifact replacement) {
        var old = jdbc.query("SELECT effective_from,effective_to FROM " + schema
                + "reference_slice WHERE edition_id=? ORDER BY effective_from",
                (rs, row) -> new Interval(time(rs, "effective_from"), time(rs, "effective_to")), previous.id());
        for (var historic : old) {
            if (!covers(replacement.slices(), historic)) throw conflict("EFFECTIVE_HISTORY_REMOVED", previous);
        }
        var actions = new HashMap<ActionKey, CorporateAction>();
        replacement.actions().forEach(action -> actions.put(new ActionKey(action.id(), action.revision()), action));
        for (var retained : jdbc.query("SELECT body FROM " + schema + "reference_action WHERE edition_id=?",
                (rs, row) -> read(rs.getString(1), CorporateAction.class), previous.id())) {
            var current = actions.get(new ActionKey(retained.id(), retained.revision()));
            if (current == null || !json(retained).equals(json(current))) {
                throw conflict("CORPORATE_ACTION_HISTORY_REWRITTEN", previous);
            }
        }
    }

    private static boolean covers(List<Slice> slices, Interval prior) {
        Instant remaining = prior.from();
        for (var slice : slices) {
            if (slice.effectiveTo() != null && !slice.effectiveTo().isAfter(remaining)) continue;
            if (slice.effectiveFrom().isAfter(remaining)) return false;
            if (slice.effectiveTo() == null || prior.to() != null && !slice.effectiveTo().isBefore(prior.to())) return true;
            remaining = slice.effectiveTo();
        }
        return false;
    }

    private List<Object[]> newIdentityBindings(Artifact artifact) {
        var manifest = artifact.manifest();
        var candidate = new HashMap<IdentityKey, String>();
        artifact.slices().forEach(slice -> slice.members().forEach(member -> candidate.putAll(
                ReferenceValidator.memberBindings(member))));
        Map<IdentityKey, String> existing = new HashMap<>();
        jdbc.query("SELECT identity_kind,canonical_id,binding FROM " + schema
                + "reference_identity WHERE index_id=? AND scope=?", rs -> {
                    existing.put(new IdentityKey(rs.getString(1), rs.getString(2)), rs.getString(3));
                }, manifest.indexId(), manifest.scope().name());
        var creations = new ArrayList<Object[]>();
        candidate.forEach((key, binding) -> {
            String held = existing.get(key);
            if (held == null) {
                creations.add(new Object[]{manifest.indexId(), manifest.scope().name(), key.kind(), key.id(), binding});
            } else if (!held.equals(binding)) {
                throw new ReferenceConflict("CANONICAL_BINDING_CHANGED", null);
            }
        });
        return creations;
    }

    private void insertSlice(UUID id, Slice slice) {
        long sliceId = jdbc.queryForObject("INSERT INTO " + schema + """
                reference_slice(edition_id,effective_from,effective_to,exception_evidence,calendar,taxonomy,weights,
                member_count,weight_coverage) VALUES (?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,?::jsonb) RETURNING id
                """, Long.class, id, sql(slice.effectiveFrom()), sql(slice.effectiveTo()), slice.exceptionEvidence(),
                json(slice.calendar()), json(slice.taxonomy()), json(slice.weights()), slice.members().size(),
                json(WeightMath.coverage(slice.weights(), slice.members(), settings.reference().exactWeightTolerance())));
        var members = new ArrayList<Object[]>();
        var listings = new ArrayList<Object[]>();
        var symbols = new ArrayList<Object[]>();
        var tokens = new ArrayList<Object[]>();
        for (var member : slice.members()) {
            members.add(new Object[]{sliceId, member.companyId(), member.issuerId(), member.securityId(),
                    member.isin(), member.sectorId(), json(member)});
            var listingSet = new ArrayList<>(member.alternateListings());
            listingSet.addFirst(member.primaryListing());
            for (var listing : listingSet) {
                listings.add(new Object[]{sliceId, listing.id(), member.companyId()});
                var spellings = new ArrayList<>(listing.aliases());
                spellings.addFirst(listing.symbol());
                spellings.forEach(symbol -> symbols.add(new Object[]{sliceId, listing.exchange(), listing.segment(),
                        listing.series(), symbol, listing.id()}));
                listing.mappings().forEach(mapping -> tokens.add(new Object[]{sliceId, mapping.provider(),
                        mapping.token(), listing.id()}));
            }
        }
        jdbc.batchUpdate("INSERT INTO " + schema + """
                reference_member(slice_id,company_id,issuer_id,security_id,isin,sector_id,body)
                VALUES (?,?,?,?,?,?,?::jsonb)
                """, members);
        jdbc.batchUpdate("INSERT INTO " + schema + "reference_listing VALUES (?,?,?)", listings);
        jdbc.batchUpdate("INSERT INTO " + schema + "reference_symbol VALUES (?,?,?,?,?,?)", symbols);
        jdbc.batchUpdate("INSERT INTO " + schema + "reference_token VALUES (?,?,?,?)", tokens);
    }

    private void lockScope(Manifest manifest) {
        jdbc.update("INSERT INTO " + schema + """
                reference_scope(index_id,scope,source_id) VALUES (?,?,?) ON CONFLICT DO NOTHING
                """, manifest.indexId(), manifest.scope().name(), manifest.sourceId());
        var source = jdbc.queryForObject("SELECT source_id FROM " + schema
                + "reference_scope WHERE index_id=? AND scope=? FOR UPDATE", String.class,
                manifest.indexId(), manifest.scope().name());
        if (!manifest.sourceId().equals(source)) throw new ReferenceConflict("REFERENCE_SOURCE_CHANGED", null);
    }

    private ReferenceEdition latest(Manifest manifest) {
        return jdbc.query("SELECT " + EDITION + " FROM " + schema + """
                reference_edition WHERE index_id=? AND scope=? AND abandoned_at IS NULL
                ORDER BY generation DESC LIMIT 1
                """, ReferenceRows::edition, manifest.indexId(), manifest.scope().name()).stream().findFirst().orElse(null);
    }

    private ReferenceEdition load(UUID edition) {
        return jdbc.queryForObject("SELECT " + EDITION + " FROM " + schema + "reference_edition WHERE id=?",
                ReferenceRows::edition, edition);
    }

    private void updateAttempt(UUID attempt, Stage stage, Manifest manifest, ReferenceValidator.Report report,
                               String outcome, UUID edition) {
        int changed = jdbc.update("UPDATE " + schema + """
                reference_import SET stage=?,index_id=COALESCE(?,index_id),scope=COALESCE(?,scope),
                source_id=COALESCE(?,source_id),source_version=COALESCE(?,source_version),
                edition_id=COALESCE(?,edition_id),outcome=?,
                submitted_records=COALESCE(?,submitted_records),rejected_records=COALESCE(?,rejected_records),
                issue_count=COALESCE(?,issue_count),report=COALESCE(?::jsonb,report)
                WHERE id=? AND stage NOT IN ('ACCEPTED','REJECTED')
                """, stage.name(), manifest == null ? null : manifest.indexId(),
                manifest == null || manifest.scope() == null ? null : manifest.scope().name(),
                manifest == null ? null : manifest.sourceId(), manifest == null ? null : manifest.sourceVersion(),
                edition, outcome, report == null ? null : report.submittedRecords(),
                report == null ? null : report.rejectedRecords(), report == null ? null : report.issueCount(),
                report == null ? null : json(report), attempt);
        if (changed == 1) transition(attempt, stage, ceiling(clock), outcome);
    }

    private void transition(UUID attempt, Stage stage, Instant at, String outcome) {
        jdbc.update("INSERT INTO " + schema + """
                reference_import_transition(import_id,stage,occurred_at,outcome) VALUES (?,?,?,?)
                """, attempt, stage.name(), sql(at), outcome);
    }

    private <T> T transact(Supplier<T> work) {
        return Objects.requireNonNull(transaction.execute(status -> work.get()));
    }

    private static ReferenceConflict conflict(String code, ReferenceEdition edition) {
        return new ReferenceConflict(code, edition == null ? null : edition.id());
    }
}
