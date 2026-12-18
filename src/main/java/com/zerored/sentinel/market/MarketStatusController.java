package com.zerored.sentinel.market;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MarketStatusController {
    record Status(int schemaVersion, String acquisition, String reason, MarketGateway.Health gateway, Integer pending) {}
    private final ObjectProvider<MarketRuntime> runtime;

    MarketStatusController(ObjectProvider<MarketRuntime> runtime) {
        this.runtime = runtime;
    }

    @GetMapping("/api/v1/market/status")
    Status status() {
        var running = runtime.getIfAvailable();
        if (running == null) return new Status(1, "DISABLED", "LIVE_PILOT_AUTHORIZATION_REQUIRED", null, null);
        var state = running.status();
        return new Status(1, state.acquisition(), state.reason(), state.gateway(), state.pending());
    }
}
