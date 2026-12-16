package com.quickbite.catalog.infrastructure.lock;

/**
 * A held lock. Closing it releases the lock; close() never throws, so it is safe in try-with-resources and finally.
 * Use: {@code try (LockHandle ignored = lock.lock(...)) { ... }}
 */
@FunctionalInterface
public interface LockHandle extends AutoCloseable {

    @Override
    void close();
}
