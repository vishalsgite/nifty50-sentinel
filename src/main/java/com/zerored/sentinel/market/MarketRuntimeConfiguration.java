package com.zerored.sentinel.market;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MarketSettings.class)
class MarketRuntimeConfiguration {
    MarketRuntimeConfiguration(MarketSettings settings) {
        if (settings.enabled()) {
            throw new IllegalStateException("SNT-02 broker-free build requires acquisition.enabled=false");
        }
    }
}
