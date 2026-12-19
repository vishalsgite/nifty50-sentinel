package com.zerored.sentinel.intelligence.gmie;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.slf4j.LoggerFactory;

/** Runs independently of all market and calculation workers. Only fixture origins can be constructed. */
public final class GmieRuntime implements AutoCloseable {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(GmieRuntime.class);
    private final GmieProgress progress;
    private final GmieFixtureClient client;
    private final Clock clock;
    private final List<GmieInstallation> installations;
    private final Duration refresh;
    private final Duration freshness;
    private final Function<String,String> credentials;
    private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("sentinel-gmie-fixture").factory());

    GmieRuntime(GmieProgress progress,GmieFixtureClient client,Clock clock,List<GmieInstallation> installations,
                Duration refresh,Duration freshness,Function<String,String> credentials) {
        this.progress=progress;
        this.client=client;
        this.clock=clock;
        this.installations=List.copyOf(installations);
        this.refresh=refresh;
        this.freshness=freshness;
        this.credentials=credentials;
        if (installations.isEmpty()||installations.size()>8||installations.stream().map(i->i.plan().id()).distinct().count()!=installations.size()
                ||refresh.compareTo(Duration.ofSeconds(10))<0||refresh.compareTo(Duration.ofMinutes(5))>0
                ||freshness.compareTo(refresh.multipliedBy(2))<0||freshness.compareTo(Duration.ofMinutes(15))>0
                ||refresh.getNano()!=0||freshness.getNano()!=0
                ||installations.stream().anyMatch(p->!validBearer(credentials.apply(p.credentialProperty())))) {
            throw new IllegalArgumentException("Invalid isolated GMIE plan count, cadence, retention or credentials");
        }
    }

    public List<GmieInstallation> installations() { return installations; }
    public Duration freshness() { return freshness; }

    void start() {
        installations.forEach(progress::install);
        worker.scheduleWithFixedDelay(this::refreshOnceSafely,0,1,TimeUnit.SECONDS);
    }

    private void refreshOnceSafely() {
        try { refreshOnce(); }
        catch (org.springframework.dao.DataAccessException unavailable) { LOG.warn("GMIE fixture database unavailable"); }
        catch (RuntimeException invalid) { LOG.error("GMIE fixture refresh could not complete"); }
    }

    void refreshOnce() {
        progress.maintain();
        progress.witness();
        var seconds=clock.instant().getEpochSecond();
        var decision=Instant.ofEpochSecond(seconds-Math.floorMod(seconds,refresh.toSeconds()));
        for (var installed:installations) {
            if (Thread.currentThread().isInterrupted()) return;
            for (var horizon:installed.plan().minutes()) progress.enqueue(installed,decision,horizon,freshness);
            var claim=progress.claim(installed,Duration.ofSeconds(45));
            if (claim==null) continue;
            var token=credentials.apply(installed.credentialProperty());
            var response=client.collect(claim.request(installed),token);
            progress.complete(installed,claim,response);
        }
        progress.witness();
    }

    private static boolean validBearer(String value) {
        return value!=null&&value.matches("[A-Za-z0-9_-]{43,128}");
    }

    @Override public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(6,TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException stopped) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            client.close();
        }
    }
}
