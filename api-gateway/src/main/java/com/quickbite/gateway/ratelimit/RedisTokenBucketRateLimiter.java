package com.quickbite.gateway.ratelimit;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Mono;

/**
 * Token bucket kept in Redis (see redis/token-bucket.lua). If Redis is slow or down the request is ALLOWED: for an
 * API gateway, being briefly unprotected is better than being down. The failure is logged.
 */
public class RedisTokenBucketRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisTokenBucketRateLimiter.class);
    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(300);

    private final ReactiveStringRedisTemplate redis;
    private final RedisScript<List> script;

    public RedisTokenBucketRateLimiter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
        DefaultRedisScript<List> s = new DefaultRedisScript<>();
        s.setLocation(new ClassPathResource("redis/token-bucket.lua"));
        s.setResultType(List.class);
        this.script = s;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Mono<Decision> tryAcquire(String key, int capacity, double refillPerSecond) {
        return redis.execute(script, List.of(key), List.of(String.valueOf(capacity), String.valueOf(refillPerSecond)))
                .next()
                .map(raw -> {
                    List<Object> result = (List<Object>) raw;
                    boolean allowed = ((Number) result.get(0)).longValue() == 1L;
                    long remaining = ((Number) result.get(1)).longValue();
                    long retryAfter = ((Number) result.get(2)).longValue();
                    return allowed ? Decision.allow(remaining) : Decision.deny(retryAfter);
                })
                .timeout(REDIS_TIMEOUT)
                .onErrorResume(e -> {
                    log.warn("Rate limiter unavailable, letting the request through: {}", e.toString());
                    return Mono.just(Decision.allow(-1));
                });
    }
}
