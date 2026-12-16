package com.quickbite.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

/** Unit tests of the filter with a stub limiter: which key and limits are used, and what a denied request looks like. */
class RateLimitFilterTest {

    record Call(String key, int capacity, double refill) {
    }

    /** Records every call and answers with a fixed decision. */
    static class StubLimiter implements RateLimiter {
        final List<Call> calls = new ArrayList<>();
        Decision answer = Decision.allow(7);

        @Override
        public Mono<Decision> tryAcquire(String key, int capacity, double refillPerSecond) {
            calls.add(new Call(key, capacity, refillPerSecond));
            return Mono.just(answer);
        }
    }

    private final StubLimiter limiter = new StubLimiter();
    private final RateLimitProperties props = new RateLimitProperties(true, 20, 10, 5, 0.5);
    private final RateLimitFilter filter = new RateLimitFilter(limiter, props, new ObjectMapper());
    private final AtomicInteger chainCalls = new AtomicInteger();
    private final GatewayFilterChain chain = exchange -> {
        chainCalls.incrementAndGet();
        return Mono.empty();
    };

    private MockServerWebExchange exchange(String method, String path, String userId) {
        MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.method(
                        org.springframework.http.HttpMethod.valueOf(method), path)
                .remoteAddress(new InetSocketAddress("10.0.0.5", 5555));
        if (userId != null) {
            builder.header("X-User-Id", userId);
        }
        return MockServerWebExchange.from(builder);
    }

    @Test
    void loggedInRequestIsLimitedPerUser() {
        MockServerWebExchange ex = exchange("GET", "/api/orders", "user-1");

        filter.filter(ex, chain).block();

        assertThat(limiter.calls).containsExactly(new Call("rl:user:user-1", 20, 10));
        assertThat(chainCalls.get()).isEqualTo(1);
        assertThat(ex.getResponse().getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("7");
    }

    @Test
    void anonymousRequestIsLimitedPerIp() {
        filter.filter(exchange("GET", "/api/catalog/restaurants", null), chain).block();

        assertThat(limiter.calls).containsExactly(new Call("rl:ip:10.0.0.5", 20, 10));
    }

    @Test
    void authEndpointsUseTheStrictLimitPerIpEvenWithAUserHeader() {
        filter.filter(exchange("POST", "/api/auth/login", "user-1"), chain).block();

        assertThat(limiter.calls).containsExactly(new Call("rl:auth:10.0.0.5", 5, 0.5));
    }

    @Test
    void deniedRequestGets429WithRetryAfterAndNeverReachesDownstream() {
        limiter.answer = RateLimiter.Decision.deny(3);
        MockServerWebExchange ex = exchange("GET", "/api/orders", "user-1");

        filter.filter(ex, chain).block();

        assertThat(chainCalls.get()).isZero();
        assertThat(ex.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(ex.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("3");
        assertThat(ex.getResponse().getBodyAsString().block())
                .contains("\"status\":429")
                .contains("Too many requests");
    }

    @Test
    void rejectionsAreCountedByScopeAndAllowedRequestsAreNot() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        RateLimitFilter counting = new RateLimitFilter(limiter, props, new ObjectMapper(), meters);

        counting.filter(exchange("GET", "/api/orders", "user-1"), chain).block();           // allowed
        limiter.answer = RateLimiter.Decision.deny(2);
        counting.filter(exchange("GET", "/api/orders", "user-1"), chain).block();           // denied, per user
        counting.filter(exchange("GET", "/api/orders", "user-2"), chain).block();           // denied, per user
        counting.filter(exchange("GET", "/api/catalog/restaurants", null), chain).block();  // denied, per ip
        counting.filter(exchange("POST", "/api/auth/login", null), chain).block();          // denied, auth

        assertThat(meters.counter("ratelimit.rejected", "scope", "user").count()).isEqualTo(2);
        assertThat(meters.counter("ratelimit.rejected", "scope", "ip").count()).isEqualTo(1);
        assertThat(meters.counter("ratelimit.rejected", "scope", "auth").count()).isEqualTo(1);
    }

    @Test
    void healthChecksAndPreflightsAreNeverLimited() {
        filter.filter(exchange("GET", "/actuator/health", null), chain).block();
        filter.filter(exchange("OPTIONS", "/api/orders", null), chain).block();

        assertThat(limiter.calls).isEmpty();
        assertThat(chainCalls.get()).isEqualTo(2);
    }

    @Test
    void runsAfterTheJwtFilter() {
        assertThat(filter.getOrder()).isGreaterThan(
                new com.quickbite.gateway.filter.JwtAuthGlobalFilter(null, null).getOrder());
    }
}
