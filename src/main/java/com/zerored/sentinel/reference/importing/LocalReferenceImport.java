package com.zerored.sentinel.reference.importing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ImportOutcome;
import com.zerored.sentinel.reference.ReferenceConflict;
import com.zerored.sentinel.reference.ReferenceData.Artifact;
import com.zerored.sentinel.reference.ReferenceData.Manifest;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceValidator;
import com.zerored.sentinel.reference.ReferenceValidator.Issue;
import com.zerored.sentinel.reference.ReferenceValidator.Report;
import com.zerored.sentinel.reference.store.ReferenceWriteStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.core.JacksonException;

import static com.zerored.sentinel.reference.ImportOutcome.Disposition.*;
import static com.zerored.sentinel.reference.ReferenceFormat.ceiling;
import static com.zerored.sentinel.reference.ReferenceFormat.matches;

@Service
public class LocalReferenceImport {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(LocalReferenceImport.class);
    private final SentinelSettings.Imports settings;
    private final ReferenceValidator validator;
    private final ReferenceWriteStore store;
    private final Clock clock;
    private final MeterRegistry metrics;
    private final tools.jackson.databind.json.JsonMapper json = ReferenceFormat.mapper();

    public LocalReferenceImport(SentinelSettings settings, ReferenceValidator validator, ReferenceWriteStore store,
                                Clock clock, MeterRegistry metrics) {
        this.settings = settings.imports();
        this.validator = validator;
        this.store = store;
        this.clock = clock;
        this.metrics = metrics;
    }

    public ImportOutcome run(String file, String expected) {
        var sample = Timer.start(metrics);
        UUID attempt = UUID.randomUUID();
        ImportOutcome result = safely(attempt, () -> readAndImport(attempt, file, expected));
        var name = result.disposition().name().toLowerCase(java.util.Locale.ROOT);
        metrics.counter("sentinel.reference.imports", "outcome", name).increment();
        sample.stop(metrics.timer("sentinel.reference.import.duration", "outcome", name));
        LOG.atInfo().addKeyValue("attemptId", attempt).addKeyValue("outcome", name)
                .addKeyValue("editionId", result.editionId()).addKeyValue("issueCount", result.issueCount())
                .log("Reference import completed");
        return result;
    }

    private ImportOutcome readAndImport(UUID attempt, String file, String expected) {
        String safeName = matches(file, "[A-Za-z0-9][A-Za-z0-9._-]{0,110}[.]json") ? file : null;
        String safeDigest = matches(expected, ReferenceFormat.HEX_SHA) ? expected : null;
        if (safeName == null || safeDigest == null) {
            return rejectFile(attempt, safeName, safeDigest, null, "EXPECTED_BASENAME_AND_SHA256");
        }

        byte[] bytes;
        try {
            var root = settings.root().toRealPath();
            var path = root.resolve(safeName);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                return rejectFile(attempt, safeName, safeDigest, null, "ARTIFACT_NOT_REGULAR_FILE");
            }
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                bytes = input.readNBytes(settings.maximumBytes() + 1);
            }
        } catch (IOException | SecurityException failure) {
            return rejectFile(attempt, safeName, safeDigest, null, "ARTIFACT_UNREADABLE");
        }
        if (bytes.length > settings.maximumBytes()) {
            return rejectFile(attempt, safeName, safeDigest, null, "ARTIFACT_LIMIT_EXCEEDED");
        }

        String digest = digest(bytes);
        Instant received = ceiling(clock);
        store.stage(attempt, safeName, expected, digest, received);
        if (!digest.equals(expected)) {
            return reject(attempt, null, problem(0, "CHECKSUM_MISMATCH"), "CHECKSUM_MISMATCH", null);
        }

        Artifact artifact;
        try {
            artifact = json.readValue(bytes, Artifact.class);
        } catch (JacksonException | IllegalArgumentException failure) {
            return reject(attempt, null, problem(0, "INVALID_JSON_SCHEMA"), "INVALID_JSON_SCHEMA", null);
        }
        var report = validator.validate(artifact, digest, received);
        if (!report.valid()) return reject(attempt, null, report, "VALIDATION_REJECTED", null);
        var manifest = artifact.manifest();
        store.validated(attempt, manifest, report);
        try {
            var prepared = store.prepare(attempt, artifact, digest, received);
            var witnessed = store.witness(attempt, prepared, artifact);
            if (witnessed.disposition() == REJECTED) {
                return result(attempt, REJECTED, witnessed.edition().id(), null,
                        problem(report.submittedRecords(), "SOURCE_UNAPPROVED_AT_WITNESS"));
            }
            return result(attempt, witnessed.disposition(), witnessed.edition().id(), witnessed.edition().knownAt(), report);
        } catch (ReferenceConflict failure) {
            return reject(attempt, manifest, problem(report.submittedRecords(), failure.getMessage()),
                    failure.getMessage(), failure.affectedEdition());
        }
    }

    private ImportOutcome rejectFile(UUID attempt, String file, String expected, String actual, String code) {
        store.stage(attempt, file, expected, actual, ceiling(clock));
        return reject(attempt, null, problem(0, code), code, null);
    }

    private ImportOutcome reject(UUID attempt, Manifest manifest, Report r, String code, UUID related) {
        store.reject(attempt, manifest, r, code, related);
        return result(attempt, REJECTED, related, null, r);
    }

    private ImportOutcome safely(UUID attempt, Supplier<ImportOutcome> operation) {
        try {
            return operation.get();
        } catch (DataAccessException | TransactionException failure) {
            LOG.atWarn().addKeyValue("attemptId", attempt).addKeyValue("failureType", failure.getClass().getSimpleName())
                    .log("Reference import requires an exact artifact retry");
            return result(attempt, RETRY_REQUIRED, null, null, problem(0, "PERSISTENCE_RETRY_REQUIRED"));
        }
    }

    private static Report problem(int records, String code) {
        return new Report(records, records, 1, List.of(new Issue("artifact", code)));
    }

    private static ImportOutcome result(UUID attempt, ImportOutcome.Disposition disposition, UUID edition,
                                        Instant knownAt, Report r) {
        return new ImportOutcome(attempt, disposition, edition, knownAt,
                r.submittedRecords(), r.rejectedRecords(), r.issueCount(), r.issues());
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }
}
