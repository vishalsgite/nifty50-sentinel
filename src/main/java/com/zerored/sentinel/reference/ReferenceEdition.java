package com.zerored.sentinel.reference;

import java.time.Instant;
import java.util.UUID;

public record ReferenceEdition(UUID id, long generation, UUID predecessorId, UUID originatingImportId,
                               String sha256, Instant receivedAt, Instant knownAt, Instant approvedUntil,
                               Instant abandonedAt, ReferenceData.Manifest manifest) {
}
