package com.zerored.sentinel.market;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MarketStatusController {
    record Status(int schemaVersion, String acquisition, String reason) {}

    @GetMapping("/api/v1/market/status")
    Status status() {
        return new Status(1, "DISABLED", "LIVE_PILOT_AUTHORIZATION_REQUIRED");
    }
}
