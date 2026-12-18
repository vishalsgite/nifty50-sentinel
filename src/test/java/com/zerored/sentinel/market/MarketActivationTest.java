package com.zerored.sentinel.market;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.*;

class MarketActivationTest {
    @Test
    void acquisitionRemainsDisabledAndTheLiveGuardRejectsEnablement() {
        var context = new ApplicationContextRunner().withUserConfiguration(MarketRuntimeConfiguration.class);
        context.run(c -> assertThat(c.getBean(MarketSettings.class).enabled()).isFalse());
        context.withPropertyValues("sentinel.acquisition.enabled=true").run(c -> assertThat(c.getStartupFailure())
                .hasStackTraceContaining("requires acquisition.enabled=false"));
    }
}
