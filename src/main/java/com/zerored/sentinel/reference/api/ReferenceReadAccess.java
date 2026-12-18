package com.zerored.sentinel.reference.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;

import com.zerored.sentinel.config.SentinelSettings;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ReferenceReadAccess {
    @Bean
    FilterRegistrationBean<OncePerRequestFilter> referenceScopeAccess(SentinelSettings settings) {
        byte[] expected = settings.access().readBearer().getBytes(StandardCharsets.US_ASCII);
        var registration = new FilterRegistrationBean<OncePerRequestFilter>();
        registration.setFilter(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                var supplied = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                if (expected.length == 0 || supplied.size() != 1 || !supplied.getFirst().startsWith("Bearer ")
                        || !MessageDigest.isEqual(expected, supplied.getFirst().substring(7).getBytes(StandardCharsets.UTF_8))) {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                    response.setContentType("application/json");
                    response.getWriter().write("{\"code\":\"REFERENCE_ACCESS_DENIED\"}");
                    return;
                }
                chain.doFilter(request, response);
            }
        });
        registration.addUrlPatterns("/api/v1/reference/*", "/api/v1/market/*", "/actuator/metrics", "/actuator/metrics/*");
        registration.setName("referenceReadAccess");
        return registration;
    }
}
