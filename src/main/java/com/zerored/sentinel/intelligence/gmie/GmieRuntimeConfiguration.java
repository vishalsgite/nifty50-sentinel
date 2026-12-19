package com.zerored.sentinel.intelligence.gmie;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="sentinel.gmie",name="enabled",havingValue="true")
class GmieRuntimeConfiguration {
    @Bean(initMethod="start",destroyMethod="close")
    GmieRuntime gmieRuntime(GmieProgress progress,Clock clock,SentinelSettings sentinel,Environment environment,SslBundles tls,
                           @Value("${sentinel.gmie.origin}") URI origin,
                           @Value("${sentinel.gmie.ssl-bundle}") String trust,
                           @Value("${sentinel.gmie.plans-file}") Path configuredPlans,
                           @Value("${sentinel.gmie.deadline:PT4S}") Duration deadline,
                           @Value("${sentinel.gmie.refresh:PT30S}") Duration refresh,
                           @Value("${sentinel.gmie.freshness:PT2M}") Duration freshness) throws java.io.IOException {
        if (sentinel.provider().liveEnabled()||sentinel.access().authoritativeReads()||sentinel.access().readBearer().isEmpty()) {
            throw new IllegalArgumentException("GMIE integration requires an authenticated synthetic-only installation");
        }
        byte[] bytes;
        try (var input=Files.newInputStream(configuredPlans)) { bytes=input.readNBytes(131_073); }
        if (bytes.length>131_072) throw new IllegalArgumentException("GMIE plan configuration exceeds its bound");
        var installations=ReferenceFormat.mapper().readValue(bytes,GmieInstallation[].class);
        var client=new GmieFixtureClient(origin,tls.getBundle(trust).createSslContext(),clock,deadline,1);
        try {
            return new GmieRuntime(progress,client,clock,List.of(installations),refresh,freshness,environment::getProperty);
        } catch (RuntimeException invalid) {
            client.close();
            throw invalid;
        }
    }
}
