package com.quickbite.catalog.infrastructure.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.catalog.config.CacheProperties;
import com.quickbite.catalog.infrastructure.lock.DistributedLock;
import com.quickbite.catalog.infrastructure.lock.LockHandle;
import com.quickbite.catalog.infrastructure.lock.LockUnavailableException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Cache-aside reads on Redis.
 *
 * <p><b>Cache-aside</b>: the application owns the cache. Read: look in the cache; on a miss, load from the database and
 * store the result. Write: change the database, then evict the cache entry (see {@link CacheInvalidator}).
 *
 * <p>Problems this class handles, and how:
 * <ul>
 *   <li><b>Cache stampede</b> (a hot key expires and hundreds of requests hit the database at once): only the caller
 *       that wins a short per-key lock loads from the database; the others wait briefly for its result ("single
 *       flight"). The winner re-checks the cache after getting the lock, because someone may have filled it meanwhile.
 *       If the loader is too slow or fails, waiting callers load for themselves so no request is ever blocked for long.</li>
 *   <li><b>Cache penetration</b> (repeated requests for ids that do not exist always miss and hit the database):
 *       "not found" is cached too, as a marker, with a short TTL.</li>
 *   <li><b>Synchronised expiry</b>: TTLs get +-10% random jitter so entries created together do not all expire together.</li>
 *   <li><b>Redis down or slow</b>: the cache is an optimisation, never a dependency. Any cache or lock failure falls back
 *       to loading from the database (outcome {@link CacheOutcome#BYPASS}).</li>
 *   <li><b>Corrupt or outdated entries</b> that cannot be parsed are treated as a miss and overwritten.</li>
 * </ul>
 */
@Service
public class CacheService {

    private static final Logger log = LoggerFactory.getLogger(CacheService.class);

    /** Stored instead of a value to remember "this does not exist". Not valid JSON for any of our types. */
    static final String NULL_MARKER = "__NULL__";

    private static final long POLL_INTERVAL_MS = 25;

    private final CacheStore store;
    private final DistributedLock lock;
    private final ObjectMapper mapper;
    private final CacheProperties properties;
    private final MeterRegistry meters;

    public CacheService(
            CacheStore store,
            DistributedLock lock,
            ObjectMapper mapper,
            CacheProperties properties,
            MeterRegistry meters) {
        this.store = store;
        this.lock = lock;
        this.mapper = mapper;
        this.properties = properties;
        this.meters = meters;
    }

    /**
     * Returns the cached value for {@code key}, loading it with {@code loader} on a miss.
     *
     * @param loader reads from the source of truth; may return null meaning "does not exist". Exceptions it throws
     *               (e.g. database errors) propagate to the caller unchanged.
     */
    public <T> CachedValue<T> get(String key, TypeReference<T> type, Duration ttl, Supplier<T> loader) {
        try {
            return readThrough(key, type, ttl, loader);
        } catch (CacheStoreException | LockUnavailableException e) {
            // Only reachable before the loader ran (all later cache work is exception-safe), so the loader runs once.
            log.warn("Cache unavailable for {} ({}), reading from the database", key, e.getMessage());
            count("bypass");
            return new CachedValue<>(loader.get(), CacheOutcome.BYPASS);
        }
    }

    private <T> CachedValue<T> readThrough(String key, TypeReference<T> type, Duration ttl, Supplier<T> loader) {
        Found<T> cached = lookup(key, type);
        if (cached != null) {
            return hit(cached);
        }

        Optional<LockHandle> loadLock = lock.tryLock("cache:" + key, properties.loadLockLease());
        if (loadLock.isPresent()) {
            try (LockHandle ignored = loadLock.get()) {
                Found<T> filledMeanwhile = lookup(key, type);
                if (filledMeanwhile != null) {
                    return hit(filledMeanwhile);
                }
                return loadAndStore(key, ttl, loader);
            }
        }

        // Another caller is already loading this key: wait for its result instead of hitting the database too.
        Found<T> waited = waitForLoader(key, type);
        if (waited != null) {
            return hit(waited);
        }
        return loadAndStore(key, ttl, loader);
    }

    private <T> CachedValue<T> loadAndStore(String key, Duration ttl, Supplier<T> loader) {
        T loaded = loader.get();
        storeQuietly(key, loaded, ttl);
        count("miss");
        return new CachedValue<>(loaded, CacheOutcome.MISS);
    }

    private <T> void storeQuietly(String key, T value, Duration ttl) {
        try {
            if (value == null) {
                store.put(key, NULL_MARKER, withJitter(properties.negativeTtl()));
            } else {
                store.put(key, mapper.writeValueAsString(value), withJitter(ttl));
            }
        } catch (CacheStoreException | JsonProcessingException e) {
            // Failing to cache must never fail the request: the value was already loaded successfully.
            log.warn("Could not cache {}: {}", key, e.getMessage());
        }
    }

    /** Returns null if the key is not cached (or its content is unreadable); a Found (possibly holding null) otherwise. */
    private <T> Found<T> lookup(String key, TypeReference<T> type) {
        Optional<String> raw = store.get(key);
        if (raw.isEmpty()) {
            return null;
        }
        String json = raw.get();
        if (NULL_MARKER.equals(json)) {
            return new Found<>(null);
        }
        try {
            return new Found<>(mapper.readValue(json, type));
        } catch (JsonProcessingException e) {
            log.warn("Ignoring unreadable cache entry {}: {}", key, e.getOriginalMessage());
            return null;
        }
    }

    private <T> Found<T> waitForLoader(String key, TypeReference<T> type) {
        long deadline = System.nanoTime() + properties.loadWait().toNanos();
        while (System.nanoTime() < deadline) {
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            Found<T> found = lookup(key, type);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private <T> CachedValue<T> hit(Found<T> found) {
        count("hit");
        return new CachedValue<>(found.value(), CacheOutcome.HIT);
    }

    private void count(String result) {
        meters.counter("cache.requests", "result", result).increment();
    }

    /** +-10% random jitter. */
    static Duration withJitter(Duration ttl) {
        long millis = ttl.toMillis();
        long spread = millis / 10;
        if (spread == 0) {
            return ttl;
        }
        return Duration.ofMillis(millis + ThreadLocalRandom.current().nextLong(-spread, spread + 1));
    }

    /** A cache entry that exists. {@code value} is null for a remembered "not found". */
    private record Found<T>(T value) {
    }
}
