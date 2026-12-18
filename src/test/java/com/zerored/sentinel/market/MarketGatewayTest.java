package com.zerored.sentinel.market;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.zerored.sentinel.market.store.MarketJournal;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.junit.jupiter.api.Test;

import static com.zerored.sentinel.market.FixtureBroker.*;
import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.WireFixture.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MarketGatewayTest {
    private static final Instant T = Instant.parse("2026-12-18T04:00:00Z");

    @Test
    void sendsFiftyAndNeverEquatesDispatchWithFirstObservation() {
        var rig = new Rig(1);
        rig.cycle(3);
        assertThat(rig.socket.latest().commands).containsExactly("subscribe:50","full:50");
        assertThat(rig.gateway.health().dispatched()).isEqualTo(50);
        assertThat(rig.gateway.health().firstObserved()).isZero();
        for(int i=0;i<50;i++) rig.socket.latest().emit(frame(packet(token(i),T.getEpochSecond(),T.getEpochSecond(),12500,2,200,30,40,1)));
        assertThat(rig.frames).hasSize(50);
        rig.frames.forEach(f -> {
            var normal = new MarketNormalizer(new KiteCashDecoder(65_536,250),calendar(rig.roster.get(),T),Duration.ofSeconds(1));
            var row = normal.normalize(f).getFirst();
            rig.gateway.committed(new Result(row,Disposition.ACCEPTED,row.id(),null));
        });
        assertThat(rig.gateway.health().fresh()).isEqualTo(50);
        assertThat(rig.gateway.health().freshWeight()).isEqualByComparingTo("1.00");
        rig.clock.advance(9000);
        assertThat(rig.gateway.health().fullCoverage()).isFalse();
    }

    @Test
    void deniedSessionAndNoPositiveAllocationDoNotStartAnUpgrade() {
        var rig = new Rig(0);
        rig.cycle(4);
        assertThat(rig.socket.links).isEmpty();
        rig.bss.slots = 1;
        rig.bss.fault = 403;
        rig.clock.advance(250);
        rig.cycle(4);
        assertThat(rig.socket.links).isEmpty();
        rig.bss.fault = 0;
        rig.bss.usable = false;
        rig.clock.advance(250);
        rig.cycle(4);
        assertThat(rig.socket.links).isEmpty();
    }

    @Test
    void outageUsesBoundedCacheAndExpiryIsHard() {
        var rig = new Rig(1);
        rig.cycle(3);
        rig.bss.fault = 503;
        rig.clock.advance(500);
        rig.cycle(2);
        assertThat(rig.gateway.health().dispatched()).isEqualTo(50);
        rig.clock.advance(3000);
        rig.cycle(2);
        assertThat(rig.gateway.health().dispatched()).isZero();
        assertThat(rig.socket.latest().closeCalls).isOne();
        rig.bss.fault = 0;
        rig.bss.hardExpiry = rig.clock.instant().plusMillis(500);
        rig.clock.advance(600);
        rig.cycle(3);
        assertThat(rig.socket.links).hasSize(1);
    }

    @Test
    void uncertainResetRetainsSingleChargeUntilLatePeerClose() {
        var rig = new Rig(1);
        rig.socket.confirmClose = false;
        rig.cycle(3);
        var old = rig.socket.latest();
        old.reset();
        rig.cycle(2);
        rig.clock.advance(1500);
        rig.cycle(3);
        assertThat(rig.socket.links).hasSize(1);
        assertThat(rig.gateway.health().charged()).isOne();
        assertThat(old.abortCalls).isOne();
        old.peerClose();
        rig.cycle(4);
        assertThat(rig.socket.links).hasSize(2);
        assertThat(rig.socket.latest().full).hasSize(50);
    }

    @Test
    void pendingRotationClosesLateUpgradeBeforeReusingTheSlot() {
        var rig = new Rig(1);
        rig.socket.pending = true;
        rig.socket.confirmClose = false;
        rig.cycle(1);
        var old = rig.socket.latest();
        rig.bss.rotate();
        rig.clock.advance(250);
        rig.cycle(2);
        assertThat(rig.socket.links).hasSize(1);
        old.open();
        rig.cycle(2);
        assertThat(old.closeCalls).isOne();
        assertThat(old.subscriptions).isEmpty();
        old.peerClose();
        rig.clock.advance(600);
        rig.cycle(2);
        assertThat(rig.socket.latest().generation).isEqualTo(2);
    }

    @Test
    void activeRotationAndScopeChangesFenceOldFrames() {
        var rig = new Rig(2);
        rig.cycle(3);
        var old = rig.socket.latest();
        rig.bss.rotate();
        rig.clock.advance(250);
        rig.cycle(2);
        old.emit(frame(packet(token(0),T.getEpochSecond(),T.getEpochSecond(),12500,1,99,10,15,0)));
        assertThat(rig.frames).isEmpty();
        rig.clock.advance(600);
        rig.cycle(4);
        assertThat(rig.socket.latest().generation).isEqualTo(2);
        assertThat(rig.socket.latest().full).hasSize(50);
    }

    @Test
    void reconcilesRemovalSuspensionAndReplacementWithoutDoubleSubscription() throws Exception {
        var rig = new Rig(1);
        rig.cycle(4);
        var first = rig.roster.get();
        var revised = new HashMap<>(first.authorized());
        var removed = revised.remove(token(5));
        revised.remove(token(10));
        revised.put(token(51),new Binding(token(51),removed.companyId(),removed.issuerId(),removed.securityId(),
                removed.listingId(),removed.isin(),"RENAMED",removed.sectorId(),removed.qualifiedWeight()));
        rig.roster.set(new MarketRoster(first.indexId(),first.scope(),UUID.randomUUID(),first.sha256(),first.source(),
                T,first.validUntil(),first.calendar(),revised,50,50,1,0,true,null));
        rig.clock.advance(250);
        rig.cycle(4);
        assertThat(rig.socket.latest().commands).containsExactly("subscribe:50","full:50","unsubscribe:2","subscribe:1","full:1");
        assertThat(rig.gateway.health().authorized()).isEqualTo(49);
        assertThat(rig.gateway.health().fullCoverage()).isFalse();
        rig.roster.set(new MarketRoster(first.indexId(),first.scope(),first.edition(),first.sha256(),first.source(),
                T,first.validUntil(),first.calendar(),java.util.Map.of(),50,50,0,1,false,"MAPPING_MISSING"));
        rig.clock.advance(250);
        rig.cycle(3);
        assertThat(rig.gateway.health().dispatched()).isZero();
    }

    @Test
    void typedTokenRejectionHintsOnlyThatGeneration() {
        var rig = new Rig(1);
        rig.socket.pending = true;
        rig.cycle(1);
        rig.socket.latest().refuse(BrokerSocket.Failure.TYPED_TOKEN_REJECTION);
        rig.clock.advance(250);
        rig.cycle(3);
        assertThat(rig.bss.hints).isOne();
        assertThat(rig.socket.links).hasSize(1);
        rig.bss.rotate();
        rig.clock.advance(600);
        rig.cycle(3);
        assertThat(rig.socket.latest().generation).isEqualTo(2);
    }

    @Test
    void releaseWaitsForProvedCloseAndSharedBudgetPartitionsConsumers() throws Exception {
        var rig = new Rig(1);
        var other = new Bss(rig.clock,"mbdc-fixture",1,rig.group);
        UUID incumbent = UUID.randomUUID();
        other.claim(incumbent);
        rig.cycle(3);
        assertThat(rig.group.owner("mbdc-fixture")).isEqualTo(incumbent);
        assertThat(rig.group.owner("sentinel")).isEqualTo(rig.lease.owner());
        assertThatThrownBy(() -> rig.bss.claim(UUID.randomUUID())).isInstanceOf(com.zerored.sentinel.market.bss.BrokerSessions.Unavailable.class);
        rig.socket.confirmClose = false;
        rig.gateway.stopReceipt();
        rig.gateway.stop();
        rig.cycle(3);
        assertThat(rig.bss.releases).isZero();
        rig.socket.latest().peerClose();
        rig.cycle(2);
        assertThat(rig.bss.releases).isOne();
        assertThat(rig.gateway.health().state()).isEqualTo(MarketGateway.State.STOPPED);
        assertThat(rig.group.owner("mbdc-fixture")).isEqualTo(incumbent);
    }

    @Test
    void retriesExactDisarmAfterStorageOutageDuringStop() {
        var rig = new Rig(1);
        rig.cycle(3);
        var committedDisarm = new java.util.concurrent.atomic.AtomicBoolean();
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture storage interruption"))
                .doAnswer(call -> {
                    committedDisarm.set(true);
                    return null;
                }).when(rig.journal).disarm(any(Stream.class));
        when(rig.journal.release(rig.lease)).thenAnswer(call -> committedDisarm.get());

        rig.gateway.stopReceipt();
        assertThatCode(rig.gateway::stop).doesNotThrowAnyException();
        rig.cycle(4);
        verify(rig.journal, times(2)).disarm(any(Stream.class));
        assertThat(rig.socket.latest().closeCalls).isOne();
        assertThat(rig.bss.releases).isOne();
        assertThat(rig.gateway.health().state()).isEqualTo(MarketGateway.State.STOPPED);
    }

    @Test
    void disarmsWhenTheDeadlinePassesDuringTheDatabaseOpen() {
        var rig = new Rig(1);
        var opened = new AtomicReference<Stream>();
        when(rig.journal.open(eq(rig.lease), anyLong(), anyLong(), any(UUID.class), any(Instant.class)))
                .thenAnswer(call -> {
                    var stream = new Stream(rig.lease, 1, call.getArgument(1), call.getArgument(3));
                    opened.set(stream);
                    rig.clock.advance(10_000);
                    return stream;
                });
        rig.cycle(1);
        rig.gateway.stop();
        rig.cycle(3);

        assertThat(rig.socket.links).isEmpty();
        verify(rig.journal).disarm(opened.get());
        assertThat(rig.bss.releases).isOne();
        assertThat(rig.gateway.health().state()).isEqualTo(MarketGateway.State.STOPPED);
    }

    @Test
    void doesNotCreateASocketWhenTheSqlOpenOutcomeIsUnknown() {
        var rig = new Rig(1);
        when(rig.journal.open(eq(rig.lease), anyLong(), anyLong(), any(UUID.class), any(Instant.class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("fixture commit acknowledgement lost"));

        assertThatCode(() -> rig.cycle(1)).doesNotThrowAnyException();
        assertThat(rig.socket.links).isEmpty();
        rig.gateway.stop();
        rig.cycle(3);
        verify(rig.journal).disarmUnopened(rig.lease);
        assertThat(rig.bss.releases).isOne();
        assertThat(rig.gateway.health().state()).isEqualTo(MarketGateway.State.STOPPED);
    }

    @Test
    void countsFramesWithheldAfterTheReceiptGateCloses() {
        var rig = new Rig(1);
        rig.cycle(3);
        rig.gateway.stopReceipt();
        rig.socket.latest().emit(frame(packet(token(1), T.getEpochSecond(), T.getEpochSecond(),
                12500, 5, 200, 20, 30, 0)));

        assertThat(rig.frames).isEmpty();
        assertThat(rig.gateway.health().withheldFrames()).isOne();
    }

    private static final class Rig {
        final MutableClock clock = new MutableClock();
        final Lease lease = new Lease(Scope.SYNTHETIC,UUID.randomUUID(),1);
        final AllocationGroup group = new AllocationGroup(2);
        final Bss bss;
        final Socket socket = new Socket();
        final AtomicReference<MarketRoster> roster = new AtomicReference<>(roster(T));
        final ArrayList<MarketNormalizer.Frame> frames = new ArrayList<>();
        final MarketGateway gateway;
        final MarketJournal journal = mock(MarketJournal.class);

        Rig(int slots) {
            bss = new Bss(clock,"sentinel",slots,group);
            var epochs = new AtomicLong();
            when(journal.owns(lease)).thenReturn(true);
            when(journal.open(eq(lease),anyLong(),anyLong(),any(UUID.class),any(Instant.class))).thenAnswer(i ->
                    new Stream(lease,epochs.incrementAndGet(),i.getArgument(1),i.getArgument(3)));
            when(journal.renew(any(Stream.class),anyLong(),any(Instant.class))).thenReturn(true);
            when(journal.release(lease)).thenReturn(true);
            gateway = new MarketGateway(lease,journal,bss,authority("sentinel",2),socket,roster::get,frames::add,
                    options(2),new MarketGateway.Grant("fixture","demo-fixture",T.plusSeconds(3600),Duration.ofHours(1),true),clock);
        }

        void cycle(int times) { for(int i=0;i<times;i++) gateway.cycle(); }
    }

    private static final class MutableClock extends Clock {
        private Instant time = T;
        void advance(long millis) { time = time.plusMillis(millis); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return time; }
    }
}
