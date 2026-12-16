package com.quickbite.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/**
 * Runs the real Lua script against a real Redis (Testcontainers; needs Docker). Each test uses its own random key,
 * so tests do not influence each other.
 *
 * <p>Runs under {@code mvn verify}.
 */
class RedisTokenBucketRateLimiterIT {

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    private static LettuceConnectionFactory factory;
    private static RedisTokenBucketRateLimiter limiter;

    @BeforeAll
    static void start() {
        REDIS.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        limiter = new RedisTokenBucketRateLimiter(new ReactiveStringRedisTemplate(factory));
    }

    @AfterAll
    static void stop() {
        factory.destroy();
        REDIS.stop();
    }

    private static String key() {
        return "rl:test:" + UUID.randomUUID();
    }

    @Test
    void allowsABurstUpToCapacityThenDenies() {
        String key = key();

        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire(key, 3, 0.01).block().allowed()).as("request %d", i + 1).isTrue();
        }
        RateLimiter.Decision fourth = limiter.tryAcquire(key, 3, 0.01).block();

        assertThat(fourth.allowed()).isFalse();
        assertThat(fourth.retryAfterSeconds()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void remainingCountsDown() {
        String key = key();

        assertThat(limiter.tryAcquire(key, 5, 0.01).block().remaining()).isEqualTo(4);
        assertThat(limiter.tryAcquire(key, 5, 0.01).block().remaining()).isEqualTo(3);
    }

    @Test
    void tokensComeBackOverTime() throws Exception {
        String key = key();
        limiter.tryAcquire(key, 2, 20).block();
        limiter.tryAcquire(key, 2, 20).block();
        assertThat(limiter.tryAcquire(key, 2, 20).block().allowed()).isFalse();

        Thread.sleep(250);   // 20 tokens/second => about 5 tokens worth of time, capped at capacity 2

        assertThat(limiter.tryAcquire(key, 2, 20).block().allowed()).isTrue();
    }

    @Test
    void differentKeysHaveSeparateBuckets() {
        String a = key();
        String b = key();
        limiter.tryAcquire(a, 1, 0.01).block();

        assertThat(limiter.tryAcquire(a, 1, 0.01).block().allowed()).isFalse();
        assertThat(limiter.tryAcquire(b, 1, 0.01).block().allowed()).isTrue();
    }

    @Test
    void failsOpenWhenRedisIsUnreachable() {
        LettuceConnectionFactory dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        dead.afterPropertiesSet();
        try {
            RedisTokenBucketRateLimiter broken = new RedisTokenBucketRateLimiter(new ReactiveStringRedisTemplate(dead));

            assertThat(broken.tryAcquire(key(), 1, 1).block().allowed()).isTrue();
        } finally {
            dead.destroy();
        }
    }
}
