package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/private/v1/operational-qualification")
@ConditionalOnProperty(name={"sentinel.operational-qualification.enabled","sentinel.basket.enabled"},havingValue="true")
final class OperationalQualificationController {
    private final OperationalCutScheduler qualified;
    private final byte[] token;
    private final ObjectProvider<OperationalPriceHistory> history;

    OperationalQualificationController(OperationalCutScheduler qualified,SentinelSettings settings,
                                       ObjectProvider<OperationalPriceHistory> history) {
        this.qualified=qualified;
        this.history=history;
        token=settings.access().readBearer().getBytes(StandardCharsets.UTF_8);
        ForecastCatalog.require(token.length>=32);
    }

    private boolean authorised(HttpServletRequest request) {
        var headers=Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        return headers.size()==1 && headers.getFirst().startsWith("Bearer ") &&
                MessageDigest.isEqual(token,headers.getFirst().substring(7).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/price-history")
    ResponseEntity<?> history(@RequestParam Instant decision,HttpServletRequest request) {
        if (!authorised(request)) return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        var boundary=history.getIfAvailable();
        if (boundary==null) return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        var result=boundary.inspect(decision);
        return ResponseEntity.status(result.status()).cacheControl(CacheControl.noStore()).body(result.body());
    }

    @GetMapping("/{basket}")
    ResponseEntity<?> read(@PathVariable UUID basket,HttpServletRequest request) {
        if (!authorised(request)) return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        var row=qualified.read(basket);
        return row==null?ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
                :ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(row);
    }
}
