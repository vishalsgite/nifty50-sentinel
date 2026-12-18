package com.zerored.sentinel.market.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.FixtureBroker;
import com.zerored.sentinel.market.KiteCashDecoder;
import com.zerored.sentinel.market.MarketGateway;
import com.zerored.sentinel.market.MarketIntake;
import com.zerored.sentinel.market.MarketNormalizer;
import com.zerored.sentinel.market.MarketRoster;
import com.zerored.sentinel.market.MarketSettings;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceQueryService;

import static com.zerored.sentinel.market.MarketData.*;
import static com.zerored.sentinel.market.WireFixture.*;

public final class MarketRecoveryChild {
    private MarketRecoveryChild() {}

    public static void main(String[] args) {
        var lease = new Lease(Scope.SYNTHETIC,UUID.fromString(args[2]),Long.parseLong(args[3]));
        if ("gateway".equals(args[4])) {
            gateway(args,lease);
            System.exit(76);
        }
        try (var app = MarketQaSupport.start(args[0],Path.of(args[1])); var sink = MarketQaSupport.sink(args[4],args[5])) {
            var journal = app.getBean(MarketJournal.class);
            var outbox = new MarketOutbox(journal,lease,sink,128,MarketQaSupport.CLOCK,() -> true,
                    new MarketOutbox.Witness() {
                @Override public void kafkaAcknowledged(List<MarketOutbox.Delivery> events,long at) {
                    if (!events.isEmpty()) Runtime.getRuntime().halt(73);
                }
            });
            outbox.publishOnce();
        }
        System.exit(74);
    }

    private static void gateway(String[] args,Lease lease) {
        try (var app = MarketQaSupport.start(args[0],Path.of(args[1]))) {
            var journal = app.getBean(MarketJournal.class);
            var ref = app.getBean(ReferenceQueryService.class);
            var rules = app.getBean(SentinelSettings.class).reference();
            var roster = MarketRoster.resolve(ref.universe(ref.cut(Scope.SYNTHETIC,null,null)),rules);
            var now = MarketQaSupport.now();
            var bss = new FixtureBroker.Bss(MarketQaSupport.CLOCK,"sentinel",1,new FixtureBroker.AllocationGroup(2));
            bss.useSession(UUID.fromString(args[5]));
            var socket = new FixtureBroker.Socket();
            var parser = new MarketNormalizer(new KiteCashDecoder(65_536,250),calendar(roster,now),Duration.ofSeconds(2));
            var buffers = new MarketSettings.Buffers(65_536,250,64,32,Duration.ofMillis(5),
                    Duration.ofSeconds(2),Duration.ofSeconds(2),Duration.ofSeconds(10));
            try (var intake = new MarketIntake(journal,lease,parser,buffers,new MarketIntake.Witness() {
                @Override public void committed(Result result,long nanos) {
                    if (result.disposition() == Disposition.ACCEPTED) Runtime.getRuntime().halt(75);
                }
            })) {
                var gateway = new MarketGateway(lease,journal,bss,FixtureBroker.authority("sentinel",1),socket,() -> roster,
                        intake::offer,FixtureBroker.options(1),new MarketGateway.Grant("fixture-hardstop","demo-fixture",
                        now.plusSeconds(120),Duration.ofMinutes(15),true),MarketQaSupport.CLOCK);
                for(int counter=0;counter<4;counter++) gateway.cycle();
                if (gateway.health().dispatched()!=50) throw new IllegalStateException("Fixture dispatch failed");
                long second=MarketQaSupport.now().getEpochSecond();
                socket.latest().emit(frame(packet(token(11),second,second,12_879,9,280,15,35,2)));
            }
        }
    }
}
