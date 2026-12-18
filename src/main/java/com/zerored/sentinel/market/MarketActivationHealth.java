package com.zerored.sentinel.market;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("marketAcquisition")
class MarketActivationHealth implements HealthIndicator {
    private final ObjectProvider<MarketRuntime> runtime;

    MarketActivationHealth(ObjectProvider<MarketRuntime> runtime) {
        this.runtime = runtime;
    }

    @Override public Health health() {
        var running = runtime.getIfAvailable();
        if (running == null) return Health.up().withDetail("acquisition", "DISABLED").build();
        var state = running.status();
        return (state.serving() ? Health.up() : Health.outOfService())
                .withDetail("acquisition", state.acquisition()).withDetail("reason", state.reason()).build();
    }
}
