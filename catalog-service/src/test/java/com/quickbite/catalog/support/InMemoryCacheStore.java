package com.quickbite.catalog.support;

import com.quickbite.catalog.infrastructure.cache.CacheStore;
import com.quickbite.catalog.infrastructure.cache.CacheStoreException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Test double for the cache store: a map that remembers the TTL it was given, and can be told to fail. */
public class InMemoryCacheStore implements CacheStore {

    private record Entry(String value, Duration ttl) {
    }

    private final Map<String, Entry> data = new ConcurrentHashMap<>();
    private volatile boolean failAll;
    private volatile boolean failPuts;

    /** Simulates Redis being down: every operation throws. */
    public void setFailAll(boolean failAll) {
        this.failAll = failAll;
    }

    /** Simulates Redis refusing writes only. */
    public void setFailPuts(boolean failPuts) {
        this.failPuts = failPuts;
    }

    @Override
    public Optional<String> get(String key) {
        if (failAll) {
            throw new CacheStoreException("simulated outage", null);
        }
        return Optional.ofNullable(data.get(key)).map(Entry::value);
    }

    @Override
    public void put(String key, String value, Duration ttl) {
        if (failAll || failPuts) {
            throw new CacheStoreException("simulated outage", null);
        }
        data.put(key, new Entry(value, ttl));
    }

    @Override
    public void delete(String... keys) {
        if (failAll) {
            throw new CacheStoreException("simulated outage", null);
        }
        for (String key : keys) {
            data.remove(key);
        }
    }

    /** Test helper: stores a raw value (e.g. corrupt JSON) bypassing the failure flags. */
    public void putRaw(String key, String value) {
        data.put(key, new Entry(value, Duration.ofMinutes(1)));
    }

    public Optional<String> rawValue(String key) {
        return Optional.ofNullable(data.get(key)).map(Entry::value);
    }

    public Duration ttlOf(String key) {
        return data.get(key).ttl();
    }

    public int size() {
        return data.size();
    }
}
