package com.quickbite.catalog.infrastructure.cache;

import java.time.Duration;
import java.util.Optional;

/**
 * Minimal string key-value store with expiry. Redis in production, an in-memory map in unit tests.
 * Implementations throw {@link CacheStoreException} when the store is unreachable.
 */
public interface CacheStore {

    Optional<String> get(String key);

    void put(String key, String value, Duration ttl);

    void delete(String... keys);
}
