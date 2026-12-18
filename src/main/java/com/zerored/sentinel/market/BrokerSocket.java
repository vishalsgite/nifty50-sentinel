package com.zerored.sentinel.market;

import java.util.List;
import java.util.concurrent.CompletionStage;

import com.zerored.sentinel.market.bss.BrokerSessions;

public interface BrokerSocket {
    interface Listener {
        void binary(byte[] data);
        void failed();
        void peerClosed();
        void frameTooLarge();
    }

    interface Channel {
        CompletionStage<Void> subscribe(List<Long> tokens);
        CompletionStage<Void> full(List<Long> tokens);
        CompletionStage<Void> unsubscribe(List<Long> tokens);
        void close();
        void abort();
    }

    enum Failure { REFUSED, TYPED_TOKEN_REJECTION, UNCERTAIN }
    record Upgrade(Channel channel, Failure failure) {}

    CompletionStage<Upgrade> connect(BrokerSessions.Access access, Listener listener);
}
