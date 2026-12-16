package com.quickbite.catalog.support;

import com.quickbite.catalog.infrastructure.lock.DistributedLock;
import com.quickbite.catalog.infrastructure.lock.LockHandle;
import com.quickbite.catalog.infrastructure.lock.LockUnavailableException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test double for the distributed lock: in-process, no expiry. Mutual exclusion works like the real one, so the
 * default methods of {@link DistributedLock} (lock, lockAll) are exercised for real. Records the order of acquisitions.
 */
public class InMemoryDistributedLock implements DistributedLock {

    private final Map<String, String> held = new ConcurrentHashMap<>();
    private final List<String> acquisitionOrder = Collections.synchronizedList(new ArrayList<>());
    private volatile boolean failAll;

    /** Simulates the lock service being down. */
    public void setFailAll(boolean failAll) {
        this.failAll = failAll;
    }

    @Override
    public Optional<LockHandle> tryLock(String key, Duration lease) {
        if (failAll) {
            throw new LockUnavailableException(new RuntimeException("simulated outage"));
        }
        String token = UUID.randomUUID().toString();
        if (held.putIfAbsent(key, token) != null) {
            return Optional.empty();
        }
        acquisitionOrder.add(key);
        LockHandle handle = () -> held.remove(key, token);
        return Optional.of(handle);
    }

    public boolean isHeld(String key) {
        return held.containsKey(key);
    }

    public int heldCount() {
        return held.size();
    }

    /** Keys in the order they were successfully acquired. */
    public List<String> acquisitionOrder() {
        return new ArrayList<>(acquisitionOrder);
    }
}
