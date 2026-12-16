package com.quickbite.ai.limits;

import com.quickbite.ai.config.AiProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Per-user limit on chat requests (each one can cost money): a fixed one-minute window counted in Redis.
 * Fixed windows allow a burst of 2x the limit around a boundary; that is acceptable for cost control (the gateway's token
 * bucket handles abuse). When Redis is down the limiter lets requests through (fail open) and logs a warning: an outage of
 * the counter must not take the chatbot down.
 */
@Component
public class ChatRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(ChatRateLimiter.class);

    private final StringRedisTemplate redis;
    private final int limitPerMinute;
    private final Clock clock;

    @Autowired   // two constructors: tell Spring which one to use (the other is for tests with a fake clock)
    public ChatRateLimiter(StringRedisTemplate redis, AiProperties properties) {
        this(redis, properties, Clock.systemUTC());
    }

    ChatRateLimiter(StringRedisTemplate redis, AiProperties properties, Clock clock) {
        this.redis = redis;
        this.limitPerMinute = properties.getLimits().getChatPerMinute();
        this.clock = clock;
    }

    /** Counts this request and says whether it is allowed. */
    public boolean tryAcquire(UUID userId) {
        return tryAcquire("chat", userId);
    }

    /** Same limit, counted separately per scope (recommendations must not use up the chat allowance). */
    public boolean tryAcquire(String scope, UUID userId) {
        try {
            long minute = clock.millis() / 60_000;
            String key = "ai:rl:" + scope + ":" + userId + ":" + minute;
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1) {
                redis.expire(key, Duration.ofSeconds(90));
            }
            return count == null || count <= limitPerMinute;
        } catch (RuntimeException e) {
            log.warn("Rate limit check failed, allowing the request: {}", e.getMessage());
            return true;
        }
    }
}