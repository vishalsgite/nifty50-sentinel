package com.zerored.sentinel.market.bss;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import com.zerored.sentinel.reference.ReferenceData.Scope;

import static com.zerored.sentinel.market.bss.BrokerSessions.*;

public final class SessionAuthority {
    public record Policy(String consumer, Account account, String apiKey, Duration maximumOutage,
                         Duration maximumValidationAge, Duration expiryMargin, int maximumSockets) {
        @Override public String toString() { return "BSS consumer policy[protected]"; }
    }

    public enum Decision { CURRENT, STALE, WITHHELD, BINDING_MISMATCH }

    private final Policy policy;
    private final Scope scope;
    private Status current;
    private Access credential;
    private Instant contactedAt = Instant.EPOCH;
    private long rejectedGeneration;

    public SessionAuthority(Policy policy, Scope scope) {
        this.policy = policy;
        this.scope = scope;
    }

    public Decision status(Status status, Instant time) {
        if (!bound(status, time)) {
            withhold();
            return Decision.BINDING_MISMATCH;
        }
        var next = status.session();
        var previous = current == null ? null : current.session();
        if (previous != null && (next.revision() < previous.revision() || next.generation() < previous.generation())) {
            return Decision.STALE;
        }
        if (previous != null && (next.generation() == previous.generation()
                && !Objects.equals(next.sessionId(), previous.sessionId())
                || next.generation() != previous.generation() && next.revision() == previous.revision())) {
            withhold();
            return Decision.BINDING_MISMATCH;
        }
        if (previous == null || next.generation() != previous.generation()) credential = null;
        current = status;
        contactedAt = time;
        if (deadline(time) == null) {
            withhold();
            return Decision.WITHHELD;
        }
        if (credential != null) credential = new Access(scope, next, credential.apiKey(), credential.accessToken());
        return Decision.CURRENT;
    }

    public boolean credential(Credentials received, Instant time) {
        if (received == null || !bound(received.status(), time) || current == null
                || !sameGeneration(received.status().session(), current.session())
                || !policy.apiKey().equals(received.apiKey()) || received.accessToken() == null
                || !received.accessToken().matches("[!-~]{1,2048}")) {
            withhold();
            return false;
        }
        if (status(received.status(), time) != Decision.CURRENT) return false;
        credential = new Access(scope, current.session(), received.apiKey(), received.accessToken());
        return true;
    }

    public Access access(Instant time) { return deadline(time) == null ? null : credential; }
    public Status current() { return current; }

    public int slots() { return current == null ? 0 : Math.min(current.socketSlots(), policy.maximumSockets()); }
    public int verifiedSlots(Allocation claim, java.util.UUID process, Instant time) {
        if (current == null || claim == null || !policy.consumer().equals(claim.consumerId())
                || !process.equals(claim.instanceId()) || claim.slots() != current.socketSlots()
                || claim.claimedAt() == null || claim.claimedAt().isAfter(time)) return 0;
        return slots();
    }

    public void withhold() {
        credential = null;
        contactedAt = Instant.EPOCH;
    }

    public boolean reject(long generation) {
        if (current == null || current.session().generation() != generation || rejectedGeneration == generation) return false;
        rejectedGeneration = generation;
        withhold();
        return true;
    }

    public Instant deadline(Instant now) {
        var s = current == null ? null : current.session();
        if (s == null || s.generation() <= rejectedGeneration || !s.usable() || slots() == 0
                || s.validatedAt() == null || s.usableUntil() == null || s.expiresAt() == null) return null;
        Instant expiry = s.expiresAt().minus(policy.expiryMargin());
        Instant until = min(min(expiry, s.usableUntil()),
                min(s.validatedAt().plus(policy.maximumValidationAge()), contactedAt.plus(policy.maximumOutage())));
        return now.isBefore(until) ? until : null;
    }

    private boolean bound(Status status, Instant now) {
        if (status == null || !policy.consumer().equals(status.consumerId()) || status.session() == null
                || status.socketSlots() < 0 || status.socketSlots() > 3) return false;
        var s = status.session();
        if (!policy.account().equals(s.scope()) || s.state() == null || s.revision() < 0 || s.generation() < 0
                || s.generation() == 0 && s.sessionId() != null
                || s.generation() > 0 && s.sessionId() == null && s.usable()) return false;
        return !s.usable() || (s.state() == State.ACTIVE || s.state() == State.DEGRADED)
                && s.generation() > 0 && s.validatedAt() != null && s.checkedAt() != null
                && !s.validatedAt().isAfter(s.checkedAt()) && !s.checkedAt().isAfter(now)
                && s.expiresAt() != null && s.usableUntil() != null && !s.usableUntil().isAfter(s.expiresAt());
    }

    private static Instant min(Instant first, Instant second) { return first.isBefore(second) ? first : second; }
    private static boolean sameGeneration(Metadata a, Metadata b) {
        return a.generation() == b.generation() && Objects.equals(a.sessionId(), b.sessionId());
    }
}
