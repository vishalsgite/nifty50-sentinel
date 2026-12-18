package com.zerored.sentinel.reference;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ImportOutcome(UUID attemptId, Disposition disposition, UUID editionId, Instant knownAt,
                            int submittedRecords, int rejectedRecords, int issueCount,
                            List<ReferenceValidator.Issue> issues) {
    public enum Stage { STAGED, VALIDATED, PENDING_VISIBILITY, ACCEPTED, REJECTED }
    public enum Disposition { ACCEPTED, ALREADY_ACCEPTED, RECOVERED, REJECTED, RETRY_REQUIRED }

    public record Transition(Stage stage, Instant occurredAt, String outcome) {}

    public record Audit(UUID attemptId, Stage stage, String artifactName, String expectedSha256, String actualSha256,
                        Instant receivedAt, String sourceId, String sourceVersion, UUID editionId,
                        String outcome, Integer submittedRecords, Integer rejectedRecords, Integer issueCount,
                        List<ReferenceValidator.Issue> issues, List<Transition> transitions) {}
}
