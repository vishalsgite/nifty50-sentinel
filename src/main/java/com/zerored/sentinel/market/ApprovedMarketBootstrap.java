package com.zerored.sentinel.market;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.function.Supplier;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.market.bss.BrokerSessions;
import com.zerored.sentinel.market.bss.HttpBrokerSessions;
import com.zerored.sentinel.market.bss.SessionAuthority;
import com.zerored.sentinel.market.store.KafkaMarketSink;
import com.zerored.sentinel.market.store.MarketJournal;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceQueryService;
import io.micrometer.core.instrument.MeterRegistry;

final class ApprovedMarketBootstrap {
    private ApprovedMarketBootstrap() {}

    public static MarketRuntime create(SentinelSettings service, MarketSettings settings, ReferenceQueryService reference,
                                       MarketJournal journal, MeterRegistry meters, Clock clock,
                                       String databaseRole, String databaseUrl) {
        var approval = ActivationApproval.verify(settings.approval(), clock);
        var right = settings.rights();
        var broker = settings.broker();
        var brokerService = service.bss();
        if (!right.keepNormalized() || !right.publishNormalized() || right.expiresAt() == null
                || approval.expiresAt().isAfter(right.expiresAt())
                || settings.calendar().file() == null
                || !java.util.Objects.equals(settings.calendar().sha256(), approval.binding().calendarSha256())
                || broker.apiKey() == null || broker.consumerBearer() == null || brokerService.baseUrl() == null
                || !service.access().authoritativeReads() || databaseRole == null || databaseUrl == null
                || settings.kafka().bootstrapServers() == null) {
            throw new IllegalStateException("Pilot rights, qualified inputs, storage or BSS binding are incomplete");
        }
        var topic = service.messaging().topicPrefix() + ".observation.v1";
        var launchBinding = new ActivationApproval.Binding(service.installationId(), service.reference().indexId(),
                right.referenceSource(), approval.binding().referenceSha256(), settings.calendar().sha256(), right.id(),
                right.expiresAt(), right.retention().toString(), right.allowUnclassifiedCollection(),
                service.storage().database(), service.storage().schema(), databaseRole, digest(databaseUrl), topic,
                settings.kafka().bootstrapServers(), brokerService.baseUrl().toString(), brokerService.consumerId(),
                broker.owner(), broker.account(), broker.application(), digest(broker.apiKey()), broker.maximumSockets());
        approval.requireBinding(launchBinding);

        Supplier<MarketRoster> roster = () -> {
            var selected = MarketRoster.resolve(reference.universe(reference.cut(Scope.AUTHORITATIVE, null, null)),
                    service.reference());
            if (!approval.binding().referenceSha256().equals(selected.sha256())) {
                return MarketRoster.unavailable(service.reference(), Scope.AUTHORITATIVE, "APPROVED_ROSTER_REQUIRED");
            }
            return selected;
        };
        var qualified = roster.get();
        Instant now = clock.instant();
        if (!qualified.validAt(now) || qualified.authorized().size() != 50
                || !right.referenceSource().equals(qualified.source()) || approval.expiresAt().isAfter(qualified.validUntil())) {
            throw new IllegalStateException("Pilot requires the exact approved and currently effective all-50 roster");
        }
        var calendar = MarketCalendar.load(settings.calendar().file(), settings.calendar().sha256());
        if (!calendar.coversContinuous(qualified, approval.startsAt(), approval.expiresAt(), now)) {
            throw new IllegalStateException("Pilot window must fit a qualified continuous exchange session");
        }

        var policy = new SessionAuthority.Policy(brokerService.consumerId(),
                new BrokerSessions.Account(broker.owner(), service.reference().requiredProvider(), broker.account(),
                        broker.application()), broker.apiKey(), broker.maximumOutage(), broker.maximumValidationAge(),
                broker.expiryMargin(), broker.maximumSockets());
        var bss = new HttpBrokerSessions(brokerService.baseUrl(), broker.consumerBearer(), broker.requestTimeout());
        var kafka = settings.kafka();
        var sink = KafkaMarketSink.secured(topic, "sentinel-" + service.installationId() + "-market-authoritative",
                kafka.bootstrapServers(), kafka.securityProtocol(), kafka.clientSecretsFile(), kafka.requestTimeout(),
                kafka.deliveryTimeout());
        var grant = new MarketGateway.Grant(right.id(), right.referenceSource(), right.expiresAt(), right.retention(),
                right.allowUnclassifiedCollection(), approval.expiresAt());
        var plan = new MarketRuntime.Plan(Scope.AUTHORITATIVE, grant, approval.maximumPendingObservations());
        return new MarketRuntime(settings, plan, journal, bss, new SessionAuthority(policy, plan.scope()),
                new KiteWebSocket(broker, settings.buffers().maximumFrameBytes()), roster, calendar, sink,
                new MarketMeters(meters), () -> {
                    journal.verifyDeploymentDatabase(databaseRole);
                    sink.verifyTopic(3, 2, right.retention());
                }, clock);
    }

    private static String digest(String value) { return MarketNormalizer.digest(value.getBytes(StandardCharsets.UTF_8)); }
}
