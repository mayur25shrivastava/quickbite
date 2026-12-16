package com.quickbite.catalog.infrastructure.cache;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
public class RedisCacheStore implements CacheStore {

    private final StringRedisTemplate redis;

    public RedisCacheStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<String> get(String key) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(key));
        } catch (DataAccessException e) {
            throw new CacheStoreException("Redis GET failed for " + key, e);
        }
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException e) {
            throw new CacheStoreException("Redis SET failed for " + key, e);
        }
    }

    @Override
    public void delete(String... keys) {
        try {
            redis.delete(List.of(keys));
        } catch (DataAccessException e) {
            throw new CacheStoreException("Redis DEL failed", e);
        }
    }
}
