package com.zerored.sentinel.market;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceData.CalendarReference;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.*;

class MarketActivationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(SentinelSettings.class)
    static class ServiceSettings {}

    @Test
    void defaultContextOmitsTheRuntimeAndMismatchedFlagsFailStartup() {
        var context = new ApplicationContextRunner().withUserConfiguration(ServiceSettings.class, MarketRuntimeConfiguration.class);
        context.run(c -> {
            assertThat(c.getBean(MarketSettings.class).enabled()).isFalse();
            assertThat(c).doesNotHaveBean(MarketRuntime.class);
        });
        context.withPropertyValues("sentinel.acquisition.enabled=true").run(c -> assertThat(c.getStartupFailure())
                .hasStackTraceContaining("Acquisition intent and the coordinated live switches must agree"));
    }

    @Test
    void liveWiringIsRejectedInTheImporter() {
        var context = new ApplicationContextRunner().withUserConfiguration(ServiceSettings.class, MarketRuntimeConfiguration.class)
                .withInitializer(c -> c.getEnvironment().setActiveProfiles("import"))
                .withPropertyValues("sentinel.acquisition.enabled=true", "sentinel.provider.live-enabled=true",
                        "sentinel.messaging.enabled=true", "sentinel.bss.enabled=true");
        context.run(c -> assertThat(c.getStartupFailure())
                .hasStackTraceContaining("The reference import process cannot start acquisition"));
    }

    @Test
    void approvalCannotOutlastCalendarKnowledge() {
        Instant at = Instant.parse("2026-12-18T04:00:00Z");
        Instant expiry = at.plusSeconds(60);
        var ref = new CalendarReference("fixture", "v1", "Asia/Kolkata", "test-evidence");
        var roster = new MarketRoster("NIFTY_50", Scope.SYNTHETIC, UUID.randomUUID(), "a".repeat(64), "fixture",
                at.minusSeconds(3600), at.plusSeconds(3600), ref, Map.of(), 50, 50, 0, 0, false, null);
        var window = new MarketCalendar.Window(MarketData.Phase.CONTINUOUS, at.minusSeconds(300), at.plusSeconds(300));
        var calendar = new MarketCalendar(new MarketCalendar.Edition(1, Scope.SYNTHETIC, ref.id(), ref.version(),
                ref.zone(), ref.evidence(), window.from(), window.to(), at.minusSeconds(900), expiry, List.of(window)));
        assertThat(calendar.coversContinuous(roster, at, expiry, at)).isTrue();
        assertThat(calendar.coversContinuous(roster, at, expiry.plusSeconds(1), at)).isFalse();
        assertThat(calendar.coversContinuous(roster, window.from().minusSeconds(1), expiry, at)).isFalse();
    }

    @Test
    void validatesExactApprovalBytesOwnerKeyWindowAndDeploymentBinding(@TempDir Path files) throws Exception {
        Instant now = Instant.parse("2026-12-18T04:00:00Z");
        var clock = Clock.fixed(now, ZoneOffset.UTC);
        var key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var binding = new ActivationApproval.Binding("test", "NIFTY_50", "qualified-source", "a".repeat(64),
                "b".repeat(64), "fixture-rights", now.plusSeconds(180), "PT1H", false,
                "sentinel", "sentinel", "runtime", "c".repeat(64),
                "sentinel.fixture", "fixture-kafka:9093", "https://fixture-bss:8443", "sentinel",
                "owner-fixture", "account-fixture", "app-fixture", "d".repeat(64), 1);
        var approval = new ActivationApproval(1, "fixture-owner-approval", now, now.plusSeconds(120), binding, 500);
        byte[] document = ReferenceFormat.mapper().writeValueAsBytes(approval);
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(document);
        var keyBytes = key.getPublic().getEncoded();
        var payload = Files.write(files.resolve("approval.json"), document);
        var signature = Files.write(files.resolve("approval.sig"), Base64.getEncoder().encode(signer.sign()));
        var publicKey = Files.write(files.resolve("owner.der"), keyBytes);
        var fileset = new ActivationApproval.Fileset(payload, signature, publicKey, MarketNormalizer.digest(keyBytes));
        var checked = ActivationApproval.verify(fileset, clock);
        checked.requireBinding(binding);
        assertThatThrownBy(() -> checked.requireBinding(null)).hasMessageContaining("does not match");
        assertThatThrownBy(() -> ActivationApproval.verify(fileset, Clock.fixed(now.plusSeconds(120), ZoneOffset.UTC)))
                .hasMessageContaining("outside its activation window");
        var wrongKey = new ActivationApproval.Fileset(payload, signature, publicKey, "0".repeat(64));
        assertThatThrownBy(() -> ActivationApproval.verify(wrongKey, clock)).hasMessageContaining("key does not match");
        Files.writeString(payload, " ");
        assertThatThrownBy(() -> ActivationApproval.verify(fileset, clock)).hasMessageContaining("signature is invalid");
    }
}
