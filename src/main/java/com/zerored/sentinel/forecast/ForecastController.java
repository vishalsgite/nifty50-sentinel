package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/private/v1/forecasts")
@ConditionalOnProperty(prefix="sentinel.forecast",name="enabled",havingValue="true")
final class ForecastController {
    private final ForecastRuntime runtime;
    private final ObjectMapper json;
    private final byte[] bearer;

    ForecastController(ForecastRuntime runtime,ObjectMapper json,Environment env) {
        this.runtime=runtime;
        this.json=json;
        bearer=env.getRequiredProperty("sentinel.forecast.bearer").getBytes(StandardCharsets.UTF_8);
    }

    @ModelAttribute void authorize(HttpServletRequest request,HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        var headers=Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (headers.size()!=1 || !headers.getFirst().startsWith("Bearer ")
                || !MessageDigest.isEqual(bearer,headers.getFirst().substring(7).getBytes(StandardCharsets.UTF_8))) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE,"Bearer");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"FORECAST_ACCESS_DENIED");
        }
    }

    @ExceptionHandler({org.springframework.dao.DataAccessException.class,org.springframework.transaction.TransactionException.class})
    ResponseEntity<JsonNode> databaseUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(json.createObjectNode().put("reason","FORECAST_STORAGE_UNAVAILABLE"));
    }

    @PostMapping JsonNode submit(@RequestParam String cut,@RequestParam String model,@RequestParam String horizon,
                                 @RequestParam String profile) {
        var id=runtime.submit(cut,model,horizon,profile);
        return json.createObjectNode().put("id",id.toString()).put("protocol",ForecastCatalog.PROTOCOL);
    }

    @GetMapping("/{id}") JsonNode status(@PathVariable UUID id) { return runtime.store.read(id,false,null); }

    @GetMapping("/{id}/result") JsonNode result(@PathVariable UUID id) { return runtime.store.read(id,true,null); }

    @GetMapping("/{id}/subjects/{listing}") JsonNode subject(@PathVariable UUID id,@PathVariable String listing) {
        return runtime.store.read(id,true,listing);
    }

    @GetMapping("/{id}/explainability") JsonNode explain(@PathVariable UUID id) {
        return ForecastExplainability.project(json,runtime.store,id,null);
    }

    @GetMapping("/{id}/explainability/{subject}") JsonNode explainSubject(@PathVariable UUID id,@PathVariable String subject) {
        return ForecastExplainability.project(json,runtime.store,id,subject);
    }

    @GetMapping("/catalog") JsonNode catalog() {
        var view=json.createObjectNode().put("qualification",ForecastCatalog.CLASSIFICATION);
        view.set("model",runtime.catalog.model());
        var cuts=view.putArray("cuts");
        for (var cut:runtime.catalog.cuts().values()) {
            var row=(tools.jackson.databind.node.ObjectNode)cut.deepCopy();
            row.put("eligible",runtime.ready() && runtime.store.eligible(runtime.catalog.modelId(),ForecastCatalog.field(cut,"id")));
            cuts.add(row);
        }
        var horizons=view.putArray("enabledHorizons");
        runtime.catalog.horizons().stream().sorted().forEach(horizons::add);
        return view;
    }

    @GetMapping("/readiness") ResponseEntity<JsonNode> readiness() {
        boolean ready=runtime.ready();
        int pending=runtime.store.pending();
        return ResponseEntity.status(ready?200:503).body(json.createObjectNode()
                .put("ready",ready).put("pending",pending).put("qualification",ForecastCatalog.CLASSIFICATION));
    }

    @PostMapping("/lane/retry/{event}")
    ResponseEntity<Void> retryLane(@PathVariable String event) {
        if (!event.matches("[0-9a-f]{64}") || runtime.lane==null || !runtime.lane.outbox.operatorRetry(event)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"LANE_RETRY_INELIGIBLE");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/authority/{id}/revoke") ResponseEntity<Void> revoke(@PathVariable String id) {
        if (!runtime.catalog.modelId().equals(id) && !runtime.catalog.cuts().containsKey(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_AUTHORITY");
        }
        if (!runtime.store.revoke(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_AUTHORITY");
        return ResponseEntity.noContent().build();
    }
}
