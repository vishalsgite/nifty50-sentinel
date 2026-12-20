package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import jakarta.servlet.http.HttpServletRequest;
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

    OperationalQualificationController(OperationalCutScheduler qualified,SentinelSettings settings) {
        this.qualified=qualified;
        token=settings.access().readBearer().getBytes(StandardCharsets.UTF_8);
        ForecastCatalog.require(token.length>=32);
    }

    @GetMapping("/{basket}")
    ResponseEntity<?> read(@PathVariable UUID basket,HttpServletRequest request) {
        var headers=Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (headers.size()!=1||!headers.getFirst().startsWith("Bearer ")||
                !MessageDigest.isEqual(token,headers.getFirst().substring(7).getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
        }
        var row=qualified.read(basket);
        return row==null?ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build()
                :ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(row);
    }
}
