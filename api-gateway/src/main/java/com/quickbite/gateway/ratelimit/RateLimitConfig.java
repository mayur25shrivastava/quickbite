package com.quickbite.gateway.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/** Creates the limiter and the filter unless {@code app.rate-limit.enabled=false}. */
@Configuration
@ConditionalOnProperty(prefix = "app.rate-limit", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RateLimitConfig {

    @Bean
    public RateLimiter rateLimiter(ReactiveStringRedisTemplate redis) {
        return new RedisTokenBucketRateLimiter(redis);
    }

    @Bean
    public RateLimitFilter rateLimitFilter(RateLimiter limiter, RateLimitProperties properties,
                                           com.fasterxml.jackson.databind.ObjectMapper objectMapper,
                                           io.micrometer.core.instrument.MeterRegistry meters) {
        return new RateLimitFilter(limiter, properties, objectMapper, meters);
    }
}
