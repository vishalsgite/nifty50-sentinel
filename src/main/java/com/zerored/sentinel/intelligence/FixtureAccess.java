package com.zerored.sentinel.intelligence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;

import com.zerored.sentinel.reference.ReferenceFormat;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class FixtureAccess {
    private FixtureAccess() {}

    public static boolean validBearer(String value) {
        return ReferenceFormat.matches(value,"[A-Za-z0-9_-]{32,160}");
    }

    public static void require(HttpServletRequest request,String expected,Instant expires,Clock clock) {
        var values=Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (!validBearer(expected)||values.size()!=1||!values.getFirst().startsWith("Bearer ")
                ||!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                values.getFirst().substring(7).getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (expires==null||!clock.instant().isBefore(expires)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
