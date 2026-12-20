package com.zerored.sentinel.forecast;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import com.zerored.sentinel.config.SentinelSettings;

@Component
@DependsOnDatabaseInitialization
@ConditionalOnProperty(prefix="sentinel.forecast",name="enabled",havingValue="true")
final class ForecastRuntime {
    final ForecastStore store;
    final ForecastCatalog catalog;
    final LanePublisher lane;
    private final ArrayList<ForecastProcess> workers = new ArrayList<>();
    private final java.util.concurrent.ScheduledExecutorService dispatch;
    private final MeterRegistry metrics;
    private final ObjectMapper json;
    private final boolean prospective;
    private final java.util.concurrent.ScheduledExecutorService decisions;

    ForecastRuntime(Environment env, SentinelSettings sentinel, JdbcTemplate jdbc, PlatformTransactionManager manager,
                    MeterRegistry metrics,ObjectMapper json,org.springframework.beans.factory.ObjectProvider<LanePublisher> publisher,
                    org.springframework.beans.factory.ObjectProvider<com.zerored.sentinel.technical.TechnicalSettings> technical,
                    com.zerored.sentinel.reference.ReferenceQueryService references) throws IOException {
        this.metrics=metrics;
        this.json=json;
        for (String setting: Set.of("sentinel.provider.live-enabled","sentinel.bss.enabled","sentinel.messaging.enabled",
                "sentinel.acquisition.enabled","sentinel.gmie.enabled")) {
            ForecastCatalog.require(!env.getProperty(setting,Boolean.class,false));
        }
        ForecastCatalog.require(Set.of("127.0.0.1","::1").contains(env.getProperty("server.address","127.0.0.1")));
        ForecastCatalog.require(env.getRequiredProperty("sentinel.forecast.bearer").length()>=32);
        int concurrency=bound(env,"workers",1,1,4);
        int queue=bound(env,"queue",18,1,200);
        int attempts=bound(env,"attempts",3,1,8);
        int timeout=bound(env,"timeout-ms",5000,250,30000);
        int poll=bound(env,"poll-ms",100,25,2000);
        int lease=bound(env,"lease-ms",15000,timeout*2+500,120000);
        Path python=path(env,"python"), code=path(env,"code"), artifacts=path(env,"artifacts");
        ForecastCatalog.require(Files.isRegularFile(python) && Files.isDirectory(code) && Files.isDirectory(artifacts));
        String pin=env.getRequiredProperty("sentinel.forecast.catalog-sha256");
        Set<String> horizons=Set.copyOf(Arrays.asList(env.getProperty("sentinel.forecast.horizons",
                "M1,M3,M5,M10,M15,M25,M30,M60,REMAINING_SESSION").split(",")));
        long assembly=System.nanoTime();
        catalog=ForecastCatalog.load(json,artifacts,pin,horizons);
        metrics.timer("sentinel.forecast.catalog.load").record(System.nanoTime()-assembly,TimeUnit.NANOSECONDS);
        var tx=new TransactionTemplate(manager);
        tx.setTimeout(5);
        lane=publisher.getIfAvailable();
        store=new ForecastStore(jdbc,tx,json,sentinel.storage().schema(),queue,attempts,lease,lane==null?null:lane.outbox);
        store.register(catalog.model(),"MODEL");
        for (var cut:catalog.cuts().values()) store.register(cut,"CUT");
        metrics.gauge("sentinel.forecast.queue",store,s -> {
            try { return s.pending(); }
            catch (org.springframework.dao.DataAccessException | TransactionException unavailable) { return Double.NaN; }
        });
        prospective=env.getProperty("sentinel.forecast.prospective.enabled",Boolean.class,false);
        if (prospective) {
            var pipeline=new ProspectivePipeline(env,sentinel,technical.getObject(),references,jdbc,manager,json,catalog,store,metrics);
            decisions=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("sentinel-forecast-cut").factory());
            decisions.scheduleWithFixedDelay(pipeline::tick,0,200,TimeUnit.MILLISECONDS);
        } else decisions=null;
        dispatch=Executors.newScheduledThreadPool(concurrency,Thread.ofPlatform().name("sentinel-forecast-",0).factory());
        for (int i=0;i<concurrency;i++) {
            var worker=new ForecastProcess(python,code,artifacts,pin,Duration.ofMillis(timeout),json,prospective);
            workers.add(worker);
            dispatch.scheduleWithFixedDelay(() -> tick(worker),0,poll,TimeUnit.MILLISECONDS);
        }
    }

    private static int bound(Environment env,String key,int fallback,int min,int max) {
        int n=env.getProperty("sentinel.forecast."+key,Integer.class,fallback);
        ForecastCatalog.require(min<=n && n<=max);
        return n;
    }

    private static Path path(Environment env,String key) {
        return Path.of(env.getRequiredProperty("sentinel.forecast."+key)).toAbsolutePath().normalize();
    }

    private final java.util.concurrent.atomic.AtomicInteger warmWorkers=new java.util.concurrent.atomic.AtomicInteger();
    private final Set<ForecastProcess> serving=java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void tick(ForecastProcess worker) {
        ForecastStore.Work job=null;
        try {
            long load=worker.warm();
            if (serving.add(worker)) warmWorkers.incrementAndGet();
            if (load>=0) metrics.timer("sentinel.forecast.artifact.load").record(load,TimeUnit.NANOSECONDS);
            job=store.claim(catalog.modelId(),catalog.cuts().keySet().stream().toList(),catalog.horizons().stream().toList(),prospective);
            if (job==null) {
                store.retireClosedJobs();
                store.witnessOutcomes();
                return;
            }
            if ("PREPARED".equals(job.state())) {
                metrics.counter("sentinel.forecast.publication").increment();
                return;
            }
            if (job.attempt()>1) metrics.counter("sentinel.forecast.recovery").increment();
            metrics.timer("sentinel.forecast.queue.wait").record(Math.max(0,job.queueNanos()),TimeUnit.NANOSECONDS);
            if (!store.authorized(job)) {
                store.fail(job,"AUTHORITY_LOST");
                return;
            }
            var input=prospective?store.input(job.cut()):null;
            var request=json.createObjectNode().put("protocol",input==null?ForecastCatalog.PROTOCOL:ProspectiveFeatures.VERSION)
                    .put("model",job.model()).put("cut",job.cut()).put("horizon",job.horizon());
            var wire=request;
            if (input!=null) {
                ForecastCatalog.require(ForecastCatalog.digest(input.body().getBytes(java.nio.charset.StandardCharsets.UTF_8)).equals(job.cut()));
                wire=request.deepCopy().put("cutBody",input.body());
            }
            var response=worker.invoke(wire);
            long validation=System.nanoTime();
            ForecastValidation.validate(response,request,input==null?catalog.cut(job.cut()):input.card(),
                    ForecastCatalog.field(catalog.model().path("selected"),job.horizon()),
                    input==null?catalog.proofs().get(job.cut()):input.proof(),catalog.model().path("blend").path(job.horizon()));
            validation=System.nanoTime()-validation;
            long inference=response.path("inferenceNanos").asLong();
            metrics.timer("sentinel.forecast.inference").record(inference,TimeUnit.NANOSECONDS);
            metrics.timer("sentinel.forecast.validation").record(validation,TimeUnit.NANOSECONDS);
            long persistence=System.nanoTime();
            if (store.prepare(job,response.path("result"),inference,validation)) {
                var result=response.path("result");
                metrics.counter("sentinel.forecast.index", "status", result.path("indexStatus").asString()).increment();
                metrics.counter("sentinel.forecast.company.withheld").increment(50-result.path("modeledCount").asInt());
            }
            metrics.timer("sentinel.forecast.persistence").record(System.nanoTime()-persistence,TimeUnit.NANOSECONDS);
        } catch (org.springframework.dao.DataAccessException | TransactionException unavailable) {
            // Leave the lease in durable storage. A committed PREPARED result is recovered without inference.
            metrics.counter("sentinel.forecast.database.unavailable").increment();
        } catch (IOException | TimeoutException | RuntimeException failure) {
            worker.stop();
            if (serving.remove(worker)) warmWorkers.decrementAndGet();
            metrics.counter("sentinel.forecast.worker.failure").increment();
            if (job!=null && "RUNNING".equals(job.state())) {
                try { store.fail(job,failure instanceof IllegalArgumentException?"INFERENCE_CONTRACT":"WORKER_UNAVAILABLE"); }
                catch (org.springframework.dao.DataAccessException | TransactionException unavailable) { /* Preserve the durable lease. */ }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    boolean ready() { return warmWorkers.get()>0; }

    UUID submit(String cut,String model,String horizon,String profile) {
        catalog.cut(cut);
        if (!catalog.modelId().equals(model) || horizon==null || !catalog.horizons().contains(horizon)
                || !ForecastCatalog.PROFILE.equals(profile)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"INCOMPATIBLE_FORECAST_REQUEST");
        }
        if (!ready()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"INFERENCE_UNAVAILABLE");
        return store.submit(model,cut,horizon);
    }

    @PreDestroy void close() {
        if (decisions!=null) decisions.shutdownNow();
        dispatch.shutdownNow();
        for (var worker:workers) worker.close();
    }
}
