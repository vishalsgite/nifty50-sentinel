package com.zerored.sentinel.history;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.springframework.context.ConfigurableApplicationContext;
import com.zerored.sentinel.reference.ReferenceFormat;

public final class HistoryLoadSeed implements AutoCloseable {
    private final HttpServer wire;
    private final LocalDate date;
    private final Instant marketOpen;
    private final AtomicInteger revision=new AtomicInteger(99);

    public HistoryLoadSeed(LocalDate date,Instant marketOpen) throws IOException {
        this.date=date;
        this.marketOpen=marketOpen;
        wire=HttpServer.create(new InetSocketAddress("127.0.0.1",0),16);
        wire.createContext("/instruments/historical/",exchange -> {
            try (exchange) {
                var stamp=DateTimeFormatter.ISO_OFFSET_DATE_TIME;
                int price=revision.get();
                var rows=List.of(List.of(stamp.format(marketOpen.atZone(History.EXCHANGE_ZONE)),price,price,price,price,100),
                        List.of(stamp.format(marketOpen.plusSeconds(300).atZone(History.EXCHANGE_ZONE)),price,price,price,price,100));
                byte[] response=ReferenceFormat.mapper().writeValueAsBytes(Map.of("status","success","data",Map.of("candles",rows)));
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        wire.start();
    }

    public URI uri() { return URI.create("http://127.0.0.1:"+wire.getAddress().getPort()); }

    public void begin(ConfigurableApplicationContext context,Instant known) {
        revision.incrementAndGet();
        var plan=new History.Plan(UUID.randomUUID(),History.Mode.RECONCILE,date,date.plusDays(1),
                Set.of(),Set.of(History.Interval.FIVE_MINUTES),known,20);
        var planner=context.getBean(HistoricalPlanner.class);
        context.getBean(HistoryStore.class).submit(plan,planner.plan(plan),1000,known.plusSeconds(900));
    }

    @Override
    public void close() { wire.stop(0); }
}
