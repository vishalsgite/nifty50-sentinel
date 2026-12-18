package com.zerored.sentinel.reference.store;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ImportOutcome;
import com.zerored.sentinel.reference.ReferenceEdition;
import com.zerored.sentinel.reference.ReferenceValidator.Report;
import com.zerored.sentinel.reference.WeightMath;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import static com.zerored.sentinel.reference.ReferenceData.*;
import static com.zerored.sentinel.reference.store.ReferenceRows.*;

@Repository
public class ReferenceReadStore {
    public enum Identity {
        COMPANY("company_id"), ISSUER("issuer_id"), SECURITY("security_id"), ISIN("isin");

        private final String column;
        Identity(String column) { this.column = column; }
    }

    public record SliceRow(long id, Instant from, Instant to, String exceptionEvidence, CalendarReference calendar,
                           Taxonomy taxonomy, WeightReference weights, int memberCount, WeightMath.Coverage coverage) {}
    public record Match(UUID listingId, Member member) {}

    private final JdbcTemplate jdbc;
    private final String prefix;
    private final String indexId;

    public ReferenceReadStore(JdbcTemplate jdbc, SentinelSettings settings) {
        this.jdbc = jdbc;
        this.prefix = settings.storage().schema() + ".";
        this.indexId = settings.reference().indexId();
    }

    public Optional<ReferenceEdition> edition(Scope scope, Instant cut) {
        return editions(scope, cut, 1).stream().findFirst();
    }

    public List<ReferenceEdition> editions(Scope scope, Instant cut, int limit) {
        return jdbc.query("SELECT " + EDITION + " FROM " + prefix + """
                reference_edition WHERE index_id=? AND scope=? AND known_at<?
                ORDER BY known_at DESC, generation DESC LIMIT ?
                """, ReferenceRows::edition, indexId, scope.name(), sql(cut), limit);
    }

    public Optional<SliceRow> slice(UUID edition, Instant effectiveAt) {
        return jdbc.query("SELECT * FROM " + prefix + """
                reference_slice WHERE edition_id=? AND effective_from<=?
                AND (effective_to IS NULL OR effective_to>?) ORDER BY effective_from DESC LIMIT 1
                """, (rs, n) -> new SliceRow(rs.getLong("id"), time(rs, "effective_from"), time(rs, "effective_to"),
                rs.getString("exception_evidence"), read(rs.getString("calendar"), CalendarReference.class),
                read(rs.getString("taxonomy"), Taxonomy.class), read(rs.getString("weights"), WeightReference.class),
                rs.getInt("member_count"), read(rs.getString("weight_coverage"), WeightMath.Coverage.class)),
                edition, sql(effectiveAt), sql(effectiveAt)).stream().findFirst();
    }

    public boolean conflicting(UUID edition, Instant cut) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + prefix
                + "reference_import i JOIN " + prefix + "reference_import_transition t ON t.import_id=i.id "
                + "WHERE i.edition_id=? AND i.outcome='SOURCE_VERSION_CONFLICT' AND t.stage='REJECTED' AND t.occurred_at<?)",
                Boolean.class, edition, sql(cut)));
    }

    public List<Member> members(long slice) {
        return jdbc.query("SELECT body FROM " + prefix + "reference_member WHERE slice_id=? ORDER BY company_id",
                (rs, row) -> read(rs.getString("body"), Member.class), slice);
    }

    public List<Member> sector(long slice, String sector) {
        return jdbc.query("SELECT body FROM " + prefix
                + "reference_member WHERE slice_id=? AND sector_id=? ORDER BY company_id",
                (rs, row) -> read(rs.getString("body"), Member.class), slice, sector);
    }

    public Optional<Member> member(long slice, Identity identity, Object value) {
        return jdbc.query("SELECT body FROM " + prefix + "reference_member WHERE slice_id=? AND "
                + identity.column + "=?", (rs, row) -> read(rs.getString("body"), Member.class), slice, value)
                .stream().findFirst();
    }

    public Optional<Match> listing(long slice, UUID listing) {
        return match("l.slice_id=? AND l.listing_id=?", "", slice, listing);
    }

    public Optional<Match> symbol(long slice, String exchange, String segment, String series, String symbol) {
        return match("s.slice_id=? AND s.exchange=? AND s.segment=? AND s.series=? AND s.symbol=?",
                " JOIN " + prefix + "reference_symbol s USING (slice_id,listing_id)", slice, exchange, segment, series, symbol);
    }

    public Optional<Match> mapping(long slice, String provider, String token) {
        return match("t.slice_id=? AND t.provider=? AND t.provider_token=?",
                " JOIN " + prefix + "reference_token t USING (slice_id,listing_id)", slice, provider, token);
    }

    public boolean providerListed(long slice, String provider) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM " + prefix
                + "reference_token WHERE slice_id=? AND provider=?)", Boolean.class, slice, provider));
    }

    private Optional<Match> match(String where, String join, Object... args) {
        return jdbc.query("SELECT l.listing_id,m.body FROM " + prefix + "reference_listing l" + join + " JOIN "
                + prefix + "reference_member m ON m.slice_id=l.slice_id AND m.company_id=l.company_id WHERE " + where,
                (rs, row) -> new Match(rs.getObject("listing_id", UUID.class), read(rs.getString("body"), Member.class)),
                args).stream().findFirst();
    }

    public List<CorporateAction> actions(UUID edition, UUID security) {
        var head = "SELECT body FROM " + prefix + "reference_action WHERE edition_id=?";
        var args = security == null ? new Object[]{edition} : new Object[]{edition, security};
        return jdbc.query(head + (security == null ? "" : " AND security_id=?") + " ORDER BY action_id,revision",
                (rs, row) -> read(rs.getString("body"), CorporateAction.class), args);
    }

    /** Operator-side read. Each attempt's recorded stages are independent of the public reference view. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true,
            isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Optional<ImportOutcome.Audit> audit(UUID attempt) {
        return jdbc.query("SELECT * FROM " + prefix + "reference_import WHERE id=?", (rs, row) -> {
            var current = read(rs.getString("report"), Report.class);
            return new ImportOutcome.Audit(attempt, ImportOutcome.Stage.valueOf(rs.getString("stage")),
                    rs.getString("artifact_name"), rs.getString("expected_sha256"), rs.getString("actual_sha256"),
                    time(rs, "received_at"), rs.getString("source_id"), rs.getString("source_version"),
                    rs.getObject("edition_id", UUID.class), rs.getString("outcome"),
                    rs.getObject("submitted_records", Integer.class), rs.getObject("rejected_records", Integer.class),
                    rs.getObject("issue_count", Integer.class), current == null ? List.of() : current.issues(),
                    List.of());
        }, attempt).stream().findFirst().map(current -> new ImportOutcome.Audit(attempt, current.stage(),
                current.artifactName(), current.expectedSha256(), current.actualSha256(), current.receivedAt(),
                current.sourceId(), current.sourceVersion(), current.editionId(), current.outcome(),
                current.submittedRecords(), current.rejectedRecords(), current.issueCount(), current.issues(),
                jdbc.query("SELECT stage,occurred_at,outcome FROM " + prefix
                        + "reference_import_transition WHERE import_id=? ORDER BY position",
                        (rs, row) -> new ImportOutcome.Transition(ImportOutcome.Stage.valueOf(rs.getString("stage")),
                                time(rs, "occurred_at"), rs.getString("outcome")), attempt)));
    }
}
