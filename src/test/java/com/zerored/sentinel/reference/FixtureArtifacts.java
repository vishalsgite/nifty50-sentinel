package com.zerored.sentinel.reference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class FixtureArtifacts {
    static final Instant RECEIPT = Instant.parse("2026-12-18T04:00:00Z");
    static final Instant EFFECTIVE = Instant.parse("2026-12-14T03:45:00Z");
    static final Instant REBALANCE = Instant.parse("2026-12-21T03:45:00Z");
    static final String FIXTURE_SHA256 = "26f0bd0c9ddd9d6f00ae0f0c0eb9ab24133f51ae2220bb47260138963c8866cf";
    static final JsonMapper JSON = ReferenceFormat.mapper();

    private FixtureArtifacts() {}

    static byte[] originalBytes() throws IOException {
        return Files.readAllBytes(Path.of("fixtures/reference/synthetic-50-v1.json"));
    }

    static ObjectNode original() throws IOException {
        return (ObjectNode) JSON.readTree(originalBytes());
    }

    static ObjectNode object(JsonNode parent, String field) {
        return (ObjectNode) parent.get(field);
    }

    static ArrayNode array(JsonNode parent, String field) {
        return (ArrayNode) parent.get(field);
    }

    static ObjectNode slice(ObjectNode input) {
        return (ObjectNode) array(input, "slices").get(0);
    }

    static ObjectNode member(ObjectNode slice, int offset) {
        return (ObjectNode) array(slice, "members").get(offset);
    }

    static ObjectNode primary(ObjectNode member) {
        return object(member, "primaryListing");
    }

    static ObjectNode position(ObjectNode member) {
        return object(member, "position");
    }

    static ReferenceData.Artifact toArtifact(ObjectNode input) {
        return JSON.treeToValue(input, ReferenceData.Artifact.class);
    }

    static ObjectNode next(String version, String predecessor) throws IOException {
        var input = original();
        object(input, "manifest").put("sourceVersion", version).put("predecessorVersion", predecessor)
                .put("change", "CORRECTION").put("publishedThrough", "2026-12-15T01:00:00Z");
        return input;
    }

    static Path file(Path directory, String name, ObjectNode input) throws IOException {
        return Files.write(directory.resolve(name), JSON.writeValueAsBytes(input));
    }

    static String digest(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new AssertionError(unavailable);
        }
    }
}
