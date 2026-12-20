package com.zerored.sentinel.forecast;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.zerored.sentinel.SentinelApplication;
import com.zerored.sentinel.market.MarketCalendar.Window;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProspectiveScheduleIT {
    private static final String MODEL="1".repeat(64);
    private static final String CUT="2".repeat(64);
    private static final String GRANT="3".repeat(64);
    private static final String CALENDAR="4".repeat(64);
    private static final List<String> HORIZONS=ForecastCatalog.TARGETS.keySet().stream().sorted().toList();

    @Test void missedAndFailedSlotsSurvivePoolInterruptionAndNextSlotFreezesOnce() throws Exception {
        var url=System.getenv("SENTINEL_IT_DB_URL");
        if (url==null || !url.matches("jdbc:postgresql://127[.]0[.]0[.]1:[0-9]{2,5}/sentinel_it_[a-f0-9]{12}")) {
            throw new IllegalStateException("Use a dedicated loopback Sentinel integration database");
        }
        var schema="sentinel_schedule_"+UUID.randomUUID().toString().replace("-","");
        var props=new HashMap<String,Object>(Map.of("spring.datasource.url",url,
                "spring.datasource.username",System.getenv("SENTINEL_IT_DB_USER"),
                "spring.datasource.password",System.getenv("SENTINEL_IT_DB_PASSWORD"),
                "sentinel.storage.database",url.substring(url.lastIndexOf('/')+1),
                "sentinel.storage.schema",schema,"spring.main.banner-mode","off","logging.level.root","WARN"));
        Instant failure,interruption,next,expiry,lowerBound;
        List<ProspectiveSchedule.Slot> slots;
        UUID edition=UUID.randomUUID();
        try (var first=start(props)) {
            var jdbc=first.getBean(JdbcTemplate.class);
            var time=now(jdbc);
            seedModelAndReference(first,schema,edition,time);
            failure=time.plusSeconds(2);
            interruption=failure.plusSeconds(2);
            next=interruption.plusSeconds(41);
            expiry=next.plusSeconds(90);
            var session=new Window(Phase.SPECIAL_CONTINUOUS,time.minusSeconds(1920),time.plusSeconds(7680));
            slots=List.of(new ProspectiveSchedule.Slot(failure,session),new ProspectiveSchedule.Slot(interruption,session),
                    new ProspectiveSchedule.Slot(next,session));
            var schedule=schedule(first,schema);
            schedule.enroll(slots,expiry,CALENDAR,HORIZONS);
            schedule.enroll(slots,expiry,CALENDAR,HORIZONS);
            assertThat(count(jdbc,schema,"prospective_decision")).isEqualTo(3);
            waitUntil(failure.plusMillis(250));
            var attempt=schedule.begin(failure);
            assertThat(attempt).isNotNull();
            assertThat(schedule.begin(failure)).isNull();
            // A failed assembly candidate never reaches the forecast store.
            schedule.failed(failure,attempt,ProspectiveSchedule.Failure.SOURCE_UNAVAILABLE);
            lowerBound=now(jdbc);
            assertThat(lowerBound).isBefore(interruption);
        }
        // No scheduler, datasource or forecast runtime can process this slot during the interruption.
        waitUntil(interruption.plusSeconds(31));
        try (var recovered=start(props)) {
            var jdbc=recovered.getBean(JdbcTemplate.class);
            var schedule=schedule(recovered,schema);
            var recovery=now(jdbc);
            schedule.enroll(slots,expiry,CALENDAR,HORIZONS);
            schedule.reconcile();
            assertThat(disposition(jdbc,schema,failure)).isEqualTo("SOURCE_UNAVAILABLE");
            assertThat(disposition(jdbc,schema,interruption)).isEqualTo("MISSED_DEADLINE");
            assertThat(jdbc.queryForObject("SELECT attempted_at IS NULL AND finalized_at>=? FROM "+
                    schema+".prospective_decision WHERE decision=?",Boolean.class,sql(recovery),sql(interruption))).isTrue();
            assertThat(schedule.begin(interruption)).isNull();
            assertThat(count(jdbc,schema,"prospective_forecast_input")).isZero();
            assertThat(count(jdbc,schema,"forecast_job")).isZero();
            waitUntil(next.plusMillis(250));
            var attempt=schedule.begin(next);
            assertThat(attempt).isNotNull();
            var store=store(recovered,schema);
            var card=ReferenceFormat.mapper().createObjectNode().put("id",CUT)
                    .put("published",now(jdbc).toString()).put("expires",expiry.toString());
            Runnable persist=()->store.freeze(card,"{}",
                    ReferenceFormat.mapper().createObjectNode(),MODEL,next,edition,"synthetic-schedule",
                    List.of(),List.of(),HORIZONS);
            var ready=new CountDownLatch(1);
            try (var pool=Executors.newFixedThreadPool(2)) {
                var entries=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
                for (int i=0;i<2;i++) entries.add(pool.submit(()->{
                    ready.await();
                    return schedule.freeze(next,attempt,CUT,persist);
                }));
                ready.countDown();
                assertThat(List.of(entries.get(0).get(8,TimeUnit.SECONDS),entries.get(1).get(8,TimeUnit.SECONDS)))
                        .containsExactlyInAnyOrder(true,false);
            }
            assertThat(disposition(jdbc,schema,next)).isEqualTo("FROZEN");
            assertThat(count(jdbc,schema,"prospective_forecast_input")).isOne();
            assertThat(count(jdbc,schema,"forecast_job")).isEqualTo(9);
            assertThat(jdbc.queryForObject("SELECT company_subjects+index_subjects FROM "+
                    schema+".prospective_decision WHERE cut_id=?",Integer.class,CUT)).isEqualTo(51);
            assertThatThrownBy(()->jdbc.update("UPDATE "+schema+".prospective_decision SET last_failure='WITHHELD' WHERE cut_id=?",CUT))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        }
    }

    private static void seedModelAndReference(ConfigurableApplicationContext context,String schema,UUID edition,Instant time) {
        var jdbc=context.getBean(JdbcTemplate.class);
        var card=ReferenceFormat.mapper().createObjectNode().put("id",MODEL)
                .put("published",time.minusSeconds(1).toString()).put("expires",time.plusSeconds(360).toString());
        store(context,schema).register(card,"MODEL");
        UUID imported=UUID.randomUUID();
        jdbc.update("INSERT INTO "+schema+".reference_scope(index_id,scope,source_id) VALUES('NIFTY_50','SYNTHETIC','schedule')");
        jdbc.update("INSERT INTO "+schema+".reference_import(id,received_at,stage) VALUES(?,?,'ACCEPTED')",imported,sql(time));
        jdbc.update("""
                INSERT INTO %s.reference_edition(id,index_id,scope,source_version,generation,import_id,sha256,received_at,known_at,manifest)
                VALUES(?,'NIFTY_50','SYNTHETIC','schedule-v1',1,?,?,?,?,'{}')
                """.formatted(schema),edition,imported,CALENDAR,sql(time),sql(time));
    }

    private static String disposition(JdbcTemplate jdbc,String schema,Instant time) {
        return jdbc.queryForObject("SELECT disposition FROM "+schema+".prospective_decision WHERE decision=?",String.class,sql(time));
    }

    private static Integer count(JdbcTemplate jdbc,String schema,String table) {
        return jdbc.queryForObject("SELECT count(*) FROM "+schema+"."+table,Integer.class);
    }

    private static Instant now(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class).toInstant().truncatedTo(ChronoUnit.MICROS);
    }

    private static void waitUntil(Instant time) throws InterruptedException {
        while (Instant.now().isBefore(time)) Thread.sleep(25);
    }

    private static ForecastStore store(ConfigurableApplicationContext context,String schema) {
        return new ForecastStore(context.getBean(JdbcTemplate.class),tx(context),ReferenceFormat.mapper(),schema,18,3,15000,null);
    }

    private static ProspectiveSchedule schedule(ConfigurableApplicationContext context,String schema) {
        return new ProspectiveSchedule(context.getBean(JdbcTemplate.class),tx(context),schema,MODEL,GRANT);
    }

    private static TransactionTemplate tx(ConfigurableApplicationContext context) {
        var tx=new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        tx.setTimeout(5);
        return tx;
    }

    private static ConfigurableApplicationContext start(Map<String,Object> props) {
        var app=new SpringApplication(SentinelApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles("integration");
        app.addInitializers(c->c.getEnvironment().getPropertySources().addFirst(new MapPropertySource("schedule-it",props)));
        return app.run();
    }
}
