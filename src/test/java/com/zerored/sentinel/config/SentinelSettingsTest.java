package com.zerored.sentinel.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

class SentinelSettingsTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Binding.class);

    @Test
    void defaultsRunWithoutAnyProviderOrPublicationConnections() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            var settings = ctx.getBean(SentinelSettings.class);
            assertThat(settings.provider().liveEnabled()).isFalse();
            assertThat(settings.bss().enabled()).isFalse();
            assertThat(settings.messaging().enabled()).isFalse();
            assertThat(settings.access().authoritativeReads()).isFalse();
            assertThat(settings.reference().sources()).isEmpty();
            assertThat(settings.reference().expectedMembers()).isEqualTo(50);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sentinel.provider.live-enabled=true", "sentinel.bss.enabled=true", "sentinel.messaging.enabled=true",
            "sentinel.storage.schema=public", "sentinel.reference.expected-members=0",
            "sentinel.bss.base-url=http://invalid.test", "sentinel.imports.maximum-bytes=100",
            "sentinel.reference.exact-weight-tolerance=0.01", "sentinel.reference.maximum-weight-age=0s",
            "sentinel.access.authoritative-reads=true", "sentinel.access.read-bearer=invalid",
            "sentinel.reference.minimum-rounded-precision=19"
    })
    void contradictoryOrUnsafeConfigurationFailsBinding(String property) {
        runner.withPropertyValues(property).run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void conflictingReferenceSourcesFailBinding() {
        runner.withPropertyValues(
                "sentinel.reference.sources.one.scope=SYNTHETIC",
                "sentinel.reference.sources.one.authority=fixture",
                "sentinel.reference.sources.one.rights-version=v1",
                "sentinel.reference.sources.two.scope=SYNTHETIC",
                "sentinel.reference.sources.two.authority=fixture",
                "sentinel.reference.sources.two.rights-version=v1"
        ).run(ctx -> assertThat(ctx).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SentinelSettings.class)
    static class Binding {}
}
