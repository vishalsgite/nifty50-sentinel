package com.zerored.sentinel.market;

import java.time.Clock;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.store.MarketJournal;
import com.zerored.sentinel.reference.ReferenceQueryService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MarketSettings.class)
class MarketRuntimeConfiguration {
    MarketRuntimeConfiguration(MarketSettings settings, SentinelSettings service, Environment environment) {
        if (settings.enabled() != service.provider().liveEnabled()) {
            throw new IllegalStateException("Acquisition intent and the coordinated live switches must agree");
        }
        if (settings.enabled() && environment.matchesProfiles("import")) {
            throw new IllegalStateException("The reference import process cannot start acquisition");
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "sentinel.acquisition", name = "enabled", havingValue = "true")
    MarketRuntime approvedAcquisition(SentinelSettings service, MarketSettings settings,
                                      ReferenceQueryService reference, MarketJournal journal,
                                      MeterRegistry meters, Clock clock, Environment environment) {
        return ApprovedMarketBootstrap.create(service, settings, reference, journal, meters, clock,
                environment.getProperty("spring.datasource.username"), environment.getProperty("spring.datasource.url"));
    }
}
