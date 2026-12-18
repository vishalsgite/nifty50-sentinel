package com.zerored.sentinel.market.bss;

import java.time.Instant;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.Scope;

public interface BrokerSessions {
    record Account(String owner, String provider, String account, String application) {}
    enum State {
        WAITING_FOR_AUTH, EXCHANGING, EXCHANGE_UNKNOWN, ACTIVE, DEGRADED, EXPIRED, INVALID,
        SUPERSEDED, LOCAL_WITHDRAWN, REVOKING, REVOKE_UNKNOWN, REVOKED, CORRUPT
    }
    record Metadata(Account scope, long revision, long generation, UUID sessionId, State state,
                    Instant expiresAt, Instant validatedAt, Instant checkedAt, Instant usableUntil,
                    boolean usable, UUID operationId) {}
    record Status(Metadata session, String consumerId, int socketSlots) {}
    record Credentials(Status status, String apiKey, String accessToken) {
        @Override public String toString() { return "Credentials[protected]"; }
    }
    record Access(Scope dataScope, Metadata session, String apiKey, String accessToken) {
        @Override public String toString() { return "Access[protected]"; }
    }
    record Allocation(String consumerId, int slots, UUID instanceId, Instant claimedAt) {}

    Status status() throws Unavailable;
    Credentials credentials(long generation) throws Unavailable;
    Allocation claim(UUID instanceId) throws Unavailable;
    void release(UUID instanceId) throws Unavailable;
    void recheck(long generation) throws Unavailable;

    final class Unavailable extends Exception {
        private final int status;
        public Unavailable(int status) {
            super("BSS consumer request failed (" + status + ")");
            this.status = status;
        }
        public int status() { return status; }
        public boolean withholds() { return status >= 400 && status < 500 && status != 429; }
    }
}
