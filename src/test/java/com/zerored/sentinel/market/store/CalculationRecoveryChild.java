package com.zerored.sentinel.market.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import com.zerored.sentinel.intelligence.CalculationDispatch;
import com.zerored.sentinel.intelligence.CalculationLedger;
import org.springframework.jdbc.core.JdbcTemplate;

public final class CalculationRecoveryChild {
    private CalculationRecoveryChild() {}

    public static void main(String[] args) throws Exception {
        try (var app=MarketQaSupport.start(args[1],Path.of(args[0]),Map.of(
                "sentinel.calculations.poll","100ms","sentinel.calculations.retry","250ms",
                "sentinel.calculations.lease","20s"),ignored -> {})) {
            var jdbc=app.getBean(JdbcTemplate.class);
            var ledger=app.getBean(CalculationLedger.class);
            var dispatch=app.getBean(CalculationDispatch.class);
            boolean stopBeforeAcknowledgement="stop-after-persist".equals(args[2]);
            var persisted=new CountDownLatch(1);
            dispatch.register(List.of("HISTORY"),ledger.databaseNow().plusSeconds(120),Duration.ofSeconds(1),
                    () -> { if (!stopBeforeAcknowledgement) ledger.witness("technical"); },work -> {
                        ledger.appendOperational(new CalculationLedger.Draft("technical",work.subject(),"process-recovery",
                                work.market(),ledger.databaseNow(),List.of(work.source().toString()),
                                Map.of("value",123),null,work.retainUntil()),work);
                        if (stopBeforeAcknowledgement) {
                            System.out.println("SNT04R CONTROL persisted calculation before work acknowledgement");
                            try {
                                new CountDownLatch(1).await();
                            } catch (InterruptedException stop) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException("Interrupted fixture wait",stop);
                            }
                        }
                        persisted.countDown();
                    });
            try {
                if (!persisted.await(70,java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Calculation dispatch did not reach the expected checkpoint");
                }
                long limit=System.nanoTime()+Duration.ofSeconds(10).toNanos();
                while (jdbc.queryForObject("SELECT count(*) FROM "+args[1]+".calculation_work",Long.class)!=0
                        && System.nanoTime()<limit) Thread.sleep(100);
                if (jdbc.queryForObject("SELECT count(*) FROM "+args[1]+".calculation_work",Long.class)!=0) {
                    throw new IllegalStateException("Calculation replay did not acknowledge the obligation");
                }
                System.out.println("SNT04R CONTROL resumed the exact durable work");
            } finally {
                dispatch.close();
            }
        }
    }
}
