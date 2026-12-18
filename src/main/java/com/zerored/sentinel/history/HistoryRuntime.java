package com.zerored.sentinel.history;

import java.time.Clock;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.reference.ReferenceQueryService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sentinel.history", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(HistorySettings.class)
class HistoryRuntime {
    @Bean
    @DependsOnDatabaseInitialization
    HistoryStore historyStore(JdbcTemplate jdbc, PlatformTransactionManager manager, SentinelSettings settings) {
        return new HistoryStore(jdbc,manager,settings.storage().schema());
    }

    @Bean
    MarketCalendar historicalCalendar(HistorySettings settings) {
        return MarketCalendar.load(settings.calendarFile(),settings.calendarSha256());
    }

    @Bean
    HistoricalPlanner historicalPlanner(ReferenceQueryService reference, MarketCalendar historicalCalendar,
                                        HistorySettings settings, Clock clock) {
        return new HistoricalPlanner(reference,historicalCalendar,settings,clock);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    HistoryWorker historicalWorker(HistoryStore store, HistorySettings settings, Clock clock) {
        if (!clock.instant().isBefore(settings.fixtureExpiresAt())) {
            throw new IllegalArgumentException("Historical fixture rights have expired");
        }
        var adapter = new KiteHistoryFixture(settings.fixtureEndpoint(),settings.timeout(),clock,
                () -> new KiteHistoryFixture.Generation(1,settings.fixtureExpiresAt()));
        return new HistoryWorker(store,adapter,settings);
    }
}
