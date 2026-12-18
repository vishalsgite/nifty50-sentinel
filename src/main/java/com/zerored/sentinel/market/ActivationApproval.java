package com.zerored.sentinel.market;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

import com.zerored.sentinel.reference.ReferenceFormat;

/** A deployment approval is distinct from a data-rights grant and from a BSS session. */
public record ActivationApproval(int schemaVersion, String approvalId, Instant startsAt, Instant expiresAt,
                                 Binding binding, int maximumPendingObservations) {
    public record Fileset(Path document, Path signature, Path ownerPublicKey, String ownerPublicKeySha256) {}

    public record Binding(String installation, String indexId, String referenceSource, String referenceSha256,
                          String calendarSha256, String rightsId, Instant rightsExpiresAt, String retention,
                          boolean allowUnclassifiedCollection, String database, String schema, String databaseRole,
                          String databaseUrlSha256,
                          String topic, String kafkaBootstrapServers, String bssUrl, String consumerId, String brokerOwner,
                          String brokerAccount, String brokerApplication, String brokerPublicKeySha256, int maximumSockets) {}

    public static ActivationApproval verify(Fileset inputs, Clock clock) {
        if (inputs == null || !ReferenceFormat.matches(inputs.ownerPublicKeySha256(), ReferenceFormat.HEX_SHA)) {
            throw new IllegalStateException("Live acquisition requires a pinned owner approval key and signed deployment approval");
        }
        byte[] document = read(inputs.document(), 8192);
        byte[] key = read(inputs.ownerPublicKey(), 128);
        if (!MarketNormalizer.digest(key).equals(inputs.ownerPublicKeySha256())) {
            throw new IllegalStateException("Owner approval key does not match its provisioned fingerprint");
        }
        try {
            byte[] signature = Base64.getDecoder().decode(read(inputs.signature(), 96));
            var publicKey = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(key));
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(document);
            if (signature.length != 64 || !verifier.verify(signature)) {
                throw new IllegalArgumentException();
            }
        } catch (GeneralSecurityException | IllegalArgumentException rejected) {
            throw new IllegalStateException("Owner deployment approval signature is invalid");
        }
        ActivationApproval approval;
        try {
            approval = ReferenceFormat.mapper().readValue(document, ActivationApproval.class);
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("Owner deployment approval has an invalid document format");
        }
        if (approval == null || approval.schemaVersion() != 1
                || !ReferenceFormat.matches(approval.approvalId(), "[A-Za-z0-9._-]{1,96}")
                || !ReferenceFormat.instant(approval.startsAt()) || !ReferenceFormat.instant(approval.expiresAt())
                || !approval.startsAt().isBefore(approval.expiresAt()) || approval.binding() == null
                || approval.maximumPendingObservations() < 1 || !approval.validAt(clock.instant())) {
            throw new IllegalStateException("Owner deployment approval is incomplete or outside its activation window");
        }
        return approval;
    }

    public boolean validAt(Instant time) {
        return !time.isBefore(startsAt) && time.isBefore(expiresAt);
    }

    public void requireBinding(Binding current) {
        if (!Objects.equals(binding, current)) {
            throw new IllegalStateException("Owner deployment approval does not match the current acquisition inputs");
        }
    }

    private static byte[] read(Path file, int maximum) {
        try {
            if (file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException();
            }
            try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = in.readNBytes(maximum + 1);
                if (bytes.length == 0 || bytes.length > maximum) throw new IOException();
                return bytes;
            }
        } catch (IOException | SecurityException unavailable) {
            throw new IllegalStateException("Owner deployment approval files are absent, unreadable, or oversized");
        }
    }
}
