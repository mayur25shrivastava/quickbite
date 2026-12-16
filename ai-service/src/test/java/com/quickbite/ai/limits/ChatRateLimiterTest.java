package com.quickbite.ai.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.ai.config.AiProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class ChatRateLimiterTest {

    private final UUID user = UUID.randomUUID();
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> ops = mock(ValueOperations.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T10:00:30Z"), ZoneOffset.UTC);

    private ChatRateLimiter limiter(int perMinute) {
        AiProperties props = new AiProperties();
        props.getLimits().setChatPerMinute(perMinute);
        when(redis.opsForValue()).thenReturn(ops);
        return new ChatRateLimiter(redis, props, clock);
    }

    @Test
    void allowsUpToTheLimitAndRejectsAfter() {
        ChatRateLimiter limiter = limiter(3);
        when(ops.increment(anyString())).thenReturn(1L, 2L, 3L, 4L);

        assertThat(limiter.tryAcquire(user)).isTrue();
        assertThat(limiter.tryAcquire(user)).isTrue();
        assertThat(limiter.tryAcquire(user)).isTrue();
        assertThat(limiter.tryAcquire(user)).isFalse();
    }

    @Test
    void setsAnExpiryOnlyWhenTheWindowStarts() {
        ChatRateLimiter limiter = limiter(5);
        when(ops.increment(anyString())).thenReturn(1L, 2L);

        limiter.tryAcquire(user);
        limiter.tryAcquire(user);

        verify(redis).expire(anyString(), org.mockito.ArgumentMatchers.eq(Duration.ofSeconds(90)));
    }

    @Test
    void keyContainsTheUserAndTheMinute() {
        ChatRateLimiter limiter = limiter(5);
        when(ops.increment(anyString())).thenReturn(1L);

        limiter.tryAcquire(user);

        long minute = clock.millis() / 60_000;
        verify(ops).increment("ai:rl:chat:" + user + ":" + minute);
    }

    @Test
    void failsOpenWhenRedisIsDown() {
        ChatRateLimiter limiter = limiter(1);
        when(ops.increment(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThat(limiter.tryAcquire(user)).isTrue();
        verify(redis, never()).expire(anyString(), org.mockito.ArgumentMatchers.any(Duration.class));
    }
}
