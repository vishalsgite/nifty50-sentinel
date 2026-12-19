package com.zerored.sentinel.intelligence.gmie;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.basket.BasketState;
import com.zerored.sentinel.basket.BasketStore;
import com.zerored.sentinel.reference.ReferenceFormat;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/company-intelligence")
@ConditionalOnProperty(prefix="sentinel.company-state",name="enabled",havingValue="true")
class CompanyIntelligenceController {
    private final ObjectProvider<BasketStore> baskets;
    private final CompanyIntelligence assembler;
    private final CompanySnapshots snapshots;
    private final GmieProgress progress;
    private final ObjectProvider<GmieRuntime> runtime;
    private final byte[] operator;
    private final byte[] reader;
    private final Semaphore requestLimit=new Semaphore(2);

    CompanyIntelligenceController(ObjectProvider<BasketStore> baskets,CompanyIntelligence assembler,CompanySnapshots snapshots,GmieProgress progress,
                                  ObjectProvider<GmieRuntime> runtime,SentinelSettings settings,
                                  @Value("${sentinel.company-state.operator-bearer}") String operator) {
        if (settings.provider().liveEnabled()||settings.access().authoritativeReads()||settings.access().readBearer().isEmpty()
                ||!operator.matches("[A-Za-z0-9_-]{32,160}")||settings.access().readBearer().equals(operator)) {
            throw new IllegalArgumentException("Company synthetic state requires separate read and operator access");
        }
        this.baskets=baskets;
        this.assembler=assembler;
        this.snapshots=snapshots;
        this.progress=progress;
        this.runtime=runtime;
        this.operator=operator.getBytes(StandardCharsets.US_ASCII);
        this.reader=settings.access().readBearer().getBytes(StandardCharsets.US_ASCII);
    }

    @PostMapping("/cuts")
    ResponseEntity<?> assemble(HttpServletRequest http,@RequestBody CompanyIntelligence.Cut cut) {
        if (!matches(http,operator)) return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
        if (!requestLimit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            if (cut.knowledge().isAfter(progress.now())||cut.market().isBefore(progress.now().minus(Duration.ofDays(1)))) {
                throw new IllegalArgumentException("Company cut outside the synthetic fixture bounds");
            }
            var existing=snapshots.find(cut);
            if (existing!=null) return publish(existing);
            var gmie=runtime.getIfAvailable();
            var state=assembler.assemble(cut,gmie==null?List.of():gmie.installations(),gmie==null?Duration.ofMinutes(2):gmie.freshness());
            return publish(snapshots.persist(state));
        } finally {
            requestLimit.release();
        }
    }

    @GetMapping("/cuts/{revision}")
    ResponseEntity<?> read(HttpServletRequest http,@PathVariable UUID revision,@RequestParam Instant knownBefore) {
        if (!matches(http,reader)) return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        if (!ReferenceFormat.instant(knownBefore)||knownBefore.isAfter(progress.now())) {
            throw new IllegalArgumentException("Invalid company revision read cut");
        }
        var gmie=runtime.getIfAvailable();
        var result=snapshots.read(revision,knownBefore,gmie==null?List.of():gmie.installations());
        return result==null?ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
                :ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    @PostMapping("/baskets")
    ResponseEntity<?> basket(HttpServletRequest http,@RequestBody BasketState.Request request) {
        if (!matches(http,operator)) return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
        var store=baskets.getIfAvailable();
        if (store==null) return ResponseEntity.notFound().build();
        if (!requestLimit.tryAcquire()) return ResponseEntity.status(429).cacheControl(CacheControl.noStore()).build();
        try {
            var id=store.persist(request);
            if (!store.witness(id)) return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).build();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("revision",id));
        } catch (IllegalArgumentException blocked) {
            var reason=blocked.getMessage();
            return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(Map.of("status",
                    reason!=null&&reason.matches("[A-Z_]{3,64}")?reason:"INVALID_BASKET"));
        } finally {
            requestLimit.release();
        }
    }

    @GetMapping("/baskets/{revision}")
    ResponseEntity<?> historicalBasket(HttpServletRequest http,@PathVariable UUID revision,@RequestParam Instant knownBefore) {
        if (!matches(http,reader)) return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        var store=baskets.getIfAvailable();
        var row=store==null?null:store.read(revision,knownBefore);
        return row==null?ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
                :ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(row);
    }

    @DeleteMapping("/gmie-plans/{id}")
    ResponseEntity<?> revoke(HttpServletRequest request,@PathVariable UUID id) {
        if (!matches(request,operator)) return ResponseEntity.status(403).cacheControl(CacheControl.noStore()).build();
        var gmie=runtime.getIfAvailable();
        if (gmie!=null&&gmie.installations().stream().filter(installation->installation.plan().id().equals(id)).anyMatch(progress::revoke)) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalid() {
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of("status","INVALID_COMPANY_CUT"));
    }

    private ResponseEntity<?> publish(UUID id) {
        return snapshots.witness(id)?ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("revision",id))
                :ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(Map.of("status","UNAVAILABLE"));
    }

    private static boolean matches(HttpServletRequest request,byte[] expected) {
        var headers=Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        return headers.size()==1&&headers.getFirst().startsWith("Bearer ")
                &&MessageDigest.isEqual(expected,headers.getFirst().substring(7).getBytes(StandardCharsets.UTF_8));
    }
}
