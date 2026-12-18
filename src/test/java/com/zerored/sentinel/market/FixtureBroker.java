package com.zerored.sentinel.market;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import com.zerored.sentinel.market.bss.BrokerSessions;
import com.zerored.sentinel.market.bss.SessionAuthority;
import com.zerored.sentinel.reference.ReferenceData.Scope;

public final class FixtureBroker {
    public static final BrokerSessions.Account ACCOUNT = new BrokerSessions.Account("owner-fixture","KITE","test-account","test-app");
    public static final String PUBLIC_KEY = "public-fixture";

    public static MarketSettings.Broker options(int slots) {
        return new MarketSettings.Broker(java.net.URI.create("wss://ws.kite.trade/"),null,null,null,null,null,slots,
                Duration.ofMillis(200),Duration.ofSeconds(1),Duration.ofSeconds(2),Duration.ofSeconds(10),
                Duration.ofMillis(600),Duration.ofSeconds(3),Duration.ofMinutes(3),Duration.ofSeconds(1),
                Duration.ofSeconds(8),Duration.ofMillis(500));
    }

    public static SessionAuthority authority(String consumer,int slots) {
        return new SessionAuthority(new SessionAuthority.Policy(consumer,ACCOUNT,PUBLIC_KEY,Duration.ofSeconds(3),
                Duration.ofMinutes(3),Duration.ofSeconds(1),slots),Scope.SYNTHETIC);
    }

    public static final class AllocationGroup {
        private final Map<String, UUID> owners = new HashMap<>();
        private final int budget;
        public AllocationGroup(int budget) { this.budget = budget; }
        synchronized boolean claim(String actor, UUID id) {
            UUID existing = owners.get(actor);
            if (existing != null) return id.equals(existing);
            if (owners.size() >= budget) return false;
            owners.put(actor,id);
            return true;
        }
        synchronized void release(String actor, UUID id) throws BrokerSessions.Unavailable {
            if (owners.containsKey(actor) && !id.equals(owners.get(actor))) throw new BrokerSessions.Unavailable(409);
            owners.remove(actor,id);
        }
        synchronized UUID owner(String actor) { return owners.get(actor); }
    }

    public static final class Bss implements BrokerSessions {
        final Clock clock;
        final String consumer;
        final AllocationGroup group;
        int slots;
        long generation = 1;
        long revision = 6;
        UUID session = UUID.randomUUID();
        UUID lastClaim;
        Instant hardExpiry;
        int fault, hints, releases, exactFetches;
        boolean usable = true;
        State state = State.ACTIVE;

        public Bss(Clock clock,String consumer,int slots,AllocationGroup group) {
            this.clock = clock;
            this.consumer = consumer;
            this.slots = slots;
            this.group = group;
        }
        void rotate() { generation++; revision++; session = UUID.randomUUID(); }
        public void useSession(UUID sessionId) { session = sessionId; }
        public void nextGeneration() { rotate(); }
        public boolean hasClaim() { return group.owner(consumer) != null; }
        @Override public Status status() throws Unavailable {
            if (fault != 0) throw new Unavailable(fault);
            var now = clock.instant();
            Instant expires = hardExpiry == null ? now.plusSeconds(3600) : hardExpiry;
            return new Status(new Metadata(ACCOUNT,revision,generation,session,state,expires,now.minusSeconds(1),now,
                    expires.isBefore(now.plusSeconds(60)) ? expires : now.plusSeconds(60),usable,null),consumer,slots);
        }
        @Override public Credentials credentials(long exact) throws Unavailable {
            exactFetches++;
            if (exact != generation || !usable) throw new Unavailable(409);
            return new Credentials(status(),PUBLIC_KEY,"synthetic-access-value");
        }
        @Override public Allocation claim(UUID id) throws Unavailable {
            if (fault != 0) throw new Unavailable(fault);
            if (slots < 1 || !group.claim(consumer,id)) throw new Unavailable(409);
            lastClaim = id;
            return new Allocation(consumer,slots,id,clock.instant());
        }
        @Override public void release(UUID id) throws Unavailable {
            if (fault != 0) throw new Unavailable(fault);
            group.release(consumer,id);
            releases++;
        }
        @Override public void recheck(long generation) {
            if (this.generation == generation) hints++;
        }
    }

    public static final class Socket implements BrokerSocket {
        final List<Link> links = new CopyOnWriteArrayList<>();
        private volatile boolean refused;
        boolean pending;
        boolean confirmClose = true;

        @Override public CompletionStage<Upgrade> connect(BrokerSessions.Access access, Listener listener) {
            if (access.dataScope() != Scope.SYNTHETIC) throw new IllegalArgumentException("Fixture requires synthetic scope");
            var link = new Link(listener,access.session().generation());
            links.add(link);
            if (refused) link.refuse(Failure.REFUSED);
            else if (!pending) link.open();
            return link.upgrade;
        }
        public Link latest() { return links.getLast(); }
        public void refuseFutureUpgrades() { refused = true; }

        public final class Link implements Channel {
            final CompletableFuture<Upgrade> upgrade = new CompletableFuture<>();
            final Listener listener;
            final long generation;
            final Set<Long> subscriptions = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final Set<Long> full = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final List<String> commands = new CopyOnWriteArrayList<>();
            int closeCalls, abortCalls;

            Link(Listener listener,long generation) { this.listener = listener; this.generation = generation; }
            void open() { upgrade.complete(new Upgrade(this,null)); }
            void refuse(Failure failure) { upgrade.complete(new Upgrade(null,failure)); }
            public void emit(byte[] data) { listener.binary(data); }
            void peerClose() { listener.peerClosed(); }
            void reset() { listener.failed(); }
            @Override public CompletionStage<Void> subscribe(List<Long> tokens) {
                if (!tokens.isEmpty()) commands.add("subscribe:" + tokens.size());
                subscriptions.addAll(tokens);
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> full(List<Long> tokens) {
                if (!tokens.isEmpty()) commands.add("full:" + tokens.size());
                full.addAll(tokens);
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> unsubscribe(List<Long> tokens) {
                if (!tokens.isEmpty()) commands.add("unsubscribe:" + tokens.size());
                subscriptions.removeAll(tokens);
                full.removeAll(tokens);
                return CompletableFuture.completedFuture(null);
            }
            @Override public void close() {
                closeCalls++;
                if (confirmClose) peerClose();
            }
            @Override public void abort() { abortCalls++; }
        }
    }
}
