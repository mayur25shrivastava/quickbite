package com.quickbite.gateway.ratelimit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.gateway.filter.CorrelationIdGlobalFilter;
import com.quickbite.gateway.filter.GatewayHeaders;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Limits how fast one client may call the API. Runs right after JwtAuthGlobalFilter so it can use the verified
 * {@code X-User-Id}:
 *
 * <ul>
 *   <li>{@code /api/auth/**}: strict bucket per client IP (login / register brute-force protection)</li>
 *   <li>logged-in request: bucket per user id</li>
 *   <li>anonymous request (public catalog): bucket per client IP</li>
 * </ul>
 *
 * Too many requests: HTTP 429 with a {@code Retry-After} header. Health checks and CORS preflights are never limited.
 * The client IP is the TCP peer address; behind a load balancer that must be configured to preserve it (X-Forwarded-For
 * is deliberately not trusted here because clients can fake it).
 */
public class RateLimitFilter implements GlobalFilter, Ordered {

    public static final int ORDER = -190;   // JwtAuthGlobalFilter is -200

    private final RateLimiter limiter;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meters;   // null = do not count (unit tests)

    public RateLimitFilter(RateLimiter limiter, RateLimitProperties properties, ObjectMapper objectMapper) {
        this(limiter, properties, objectMapper, null);
    }

    public RateLimitFilter(
            RateLimiter limiter, RateLimitProperties properties, ObjectMapper objectMapper, MeterRegistry meters) {
        this.limiter = limiter;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.meters = meters;
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator") || HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())) {
            return chain.filter(exchange);
        }

        String key;
        String scope;
        int capacity;
        double refill;
        String userId = exchange.getRequest().getHeaders().getFirst(GatewayHeaders.USER_ID);
        if (path.startsWith("/api/auth/")) {
            key = "rl:auth:" + clientIp(exchange);
            scope = "auth";
            capacity = properties.authCapacity();
            refill = properties.authRefillPerSecond();
        } else if (userId != null && !userId.isBlank()) {
            key = "rl:user:" + userId;
            scope = "user";
            capacity = properties.capacity();
            refill = properties.refillPerSecond();
        } else {
            key = "rl:ip:" + clientIp(exchange);
            scope = "ip";
            capacity = properties.capacity();
            refill = properties.refillPerSecond();
        }

        return limiter.tryAcquire(key, capacity, refill).flatMap(decision -> {
            if (decision.allowed()) {
                if (decision.remaining() >= 0) {
                    exchange.getResponse().getHeaders().set("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
                }
                return chain.filter(exchange);
            }
            if (meters != null) {
                // Prometheus: ratelimit_rejected_total{scope="auth|user|ip"}. Only three values: no user ids as labels.
                meters.counter("ratelimit.rejected", "scope", scope).increment();
            }
            return tooManyRequests(exchange, decision.retryAfterSeconds());
        });
    }

    private static String clientIp(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        return remote.getAddress().getHostAddress();
    }

    private Mono<Void> tooManyRequests(ServerWebExchange exchange, long retryAfterSeconds) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().set("Retry-After", String.valueOf(retryAfterSeconds));
        response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);

        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", "about:blank");
        problem.put("title", HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase());
        problem.put("status", HttpStatus.TOO_MANY_REQUESTS.value());
        problem.put("detail", "Too many requests, please retry in " + retryAfterSeconds + " second(s)");
        Object correlationId = exchange.getAttribute(CorrelationIdGlobalFilter.ATTRIBUTE);
        if (correlationId != null) {
            problem.put("correlationId", correlationId);
        }
        problem.put("timestamp", Instant.now().toString());

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(problem);
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
}
