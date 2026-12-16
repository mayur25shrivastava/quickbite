package com.quickbite.catalog.infrastructure.lock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A lock shared by all instances of the service (not just threads of one JVM).
 *
 * <p>A lock has a <b>lease</b>: it expires by itself, so a crashed holder cannot block everyone forever. The price is
 * that a slow holder can lose its lock while still working (long GC pause, slow database). A distributed lock is
 * therefore an optimisation to reduce contention, never the only guard for correctness: stock changes are also
 * protected by optimistic locking (a version column) and database CHECK constraints.
 */
public interface DistributedLock {

    /** One non-blocking attempt. Empty if someone else holds the lock. Throws LockUnavailableException if the lock service is down. */
    Optional<LockHandle> tryLock(String key, Duration lease);

    /**
     * Waits up to {@code wait} for the lock, polling with a small random pause.
     *
     * @throws LockTimeoutException if it could not be acquired in time
     */
    default LockHandle lock(String key, Duration wait, Duration lease) {
        long deadline = System.nanoTime() + wait.toNanos();
        while (true) {
            Optional<LockHandle> handle = tryLock(key, lease);
            if (handle.isPresent()) {
                return handle.get();
            }
            if (System.nanoTime() >= deadline) {
                throw new LockTimeoutException(key);
            }
            try {
                Thread.sleep(ThreadLocalRandom.current().nextLong(5, 15));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LockTimeoutException(key);
            }
        }
    }

    /**
     * Acquires several locks, in the order given. Callers must pass keys in one agreed global order (e.g. sorted):
     * if two callers took the same locks in opposite orders they could each hold one and wait forever for the other
     * (deadlock). If any lock cannot be acquired, the ones already held are released.
     * Each key gets its own {@code wait}.
     */
    default LockHandle lockAll(Collection<String> keys, Duration wait, Duration lease) {
        List<LockHandle> held = new ArrayList<>();
        try {
            for (String key : keys) {
                held.add(lock(key, wait, lease));
            }
        } catch (RuntimeException e) {
            releaseAll(held);
            throw e;
        }
        return () -> releaseAll(held);
    }

    private static void releaseAll(List<LockHandle> held) {
        // Release in reverse order of acquisition.
        for (int i = held.size() - 1; i >= 0; i--) {
            held.get(i).close();
        }
    }
}
