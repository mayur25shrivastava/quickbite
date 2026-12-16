package com.quickbite.catalog.infrastructure.lock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.catalog.support.AbstractCatalogIT;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The real Redis lock against a real Redis. */
class RedisDistributedLockIT extends AbstractCatalogIT {

    @Autowired
    private RedisDistributedLock lock;

    private static String freshKey() {
        return "it:" + UUID.randomUUID();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void onlyOneCallerHoldsTheLockAtATime() {
        String key = freshKey();

        Optional<LockHandle> first = lock.tryLock(key, Duration.ofSeconds(5));
        Optional<LockHandle> second = lock.tryLock(key, Duration.ofSeconds(5));

        assertThat(first).isPresent();
        assertThat(second).isEmpty();

        first.get().close();
        Optional<LockHandle> third = lock.tryLock(key, Duration.ofSeconds(5));
        assertThat(third).isPresent();
        third.get().close();
    }

    @Test
    void differentKeysDoNotBlockEachOther() {
        Optional<LockHandle> a = lock.tryLock(freshKey(), Duration.ofSeconds(5));
        Optional<LockHandle> b = lock.tryLock(freshKey(), Duration.ofSeconds(5));

        assertThat(a).isPresent();
        assertThat(b).isPresent();
        a.get().close();
        b.get().close();
    }

    @Test
    void lockExpiresByItselfAfterTheLease() {
        String key = freshKey();
        assertThat(lock.tryLock(key, Duration.ofMillis(200))).isPresent();

        sleep(500);

        Optional<LockHandle> afterExpiry = lock.tryLock(key, Duration.ofSeconds(5));
        assertThat(afterExpiry).as("a crashed holder must not block everyone forever").isPresent();
        afterExpiry.get().close();
    }

    @Test
    void releasingAnExpiredLockDoesNotDeleteTheNewHoldersLock() {
        String key = freshKey();
        LockHandle slowHolder = lock.tryLock(key, Duration.ofMillis(200)).orElseThrow();
        sleep(500); // the slow holder's lease ran out while it was still "working"
        LockHandle newHolder = lock.tryLock(key, Duration.ofSeconds(5)).orElseThrow();

        slowHolder.close(); // late release with the old token: must be a no-op

        assertThat(lock.tryLock(key, Duration.ofSeconds(5)))
                .as("new holder still owns the lock")
                .isEmpty();
        newHolder.close();
        Optional<LockHandle> afterRelease = lock.tryLock(key, Duration.ofSeconds(5));
        assertThat(afterRelease).isPresent();
        afterRelease.get().close();
    }

    @Test
    void waitingForABusyLockTimesOut() {
        String key = freshKey();
        LockHandle holder = lock.tryLock(key, Duration.ofSeconds(10)).orElseThrow();

        long started = System.nanoTime();
        assertThatThrownBy(() -> lock.lock(key, Duration.ofMillis(200), Duration.ofSeconds(5)))
                .isInstanceOf(LockTimeoutException.class);
        long waitedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertThat(waitedMillis).isGreaterThanOrEqualTo(180);
        holder.close();
    }

    @Test
    void waitingCallerGetsTheLockAsSoonAsItIsReleased() {
        String key = freshKey();
        LockHandle holder = lock.tryLock(key, Duration.ofSeconds(10)).orElseThrow();
        new Thread(() -> {
            sleep(150);
            holder.close();
        }).start();

        LockHandle acquired = lock.lock(key, Duration.ofSeconds(5), Duration.ofSeconds(5));

        assertThat(acquired).isNotNull();
        acquired.close();
    }

    @Test
    void lockAllReleasesWhatItAlreadyHeldWhenOneLockIsUnavailable() {
        String free = freshKey();
        String busy = freshKey();
        LockHandle busyHolder = lock.tryLock(busy, Duration.ofSeconds(10)).orElseThrow();

        assertThatThrownBy(() -> lock.lockAll(List.of(free, busy), Duration.ofMillis(100), Duration.ofSeconds(5)))
                .isInstanceOf(LockTimeoutException.class);

        Optional<LockHandle> freeAgain = lock.tryLock(free, Duration.ofSeconds(5));
        assertThat(freeAgain).as("the lock taken before the failure was released").isPresent();
        freeAgain.get().close();
        busyHolder.close();
    }

    @Test
    void lockProvidesMutualExclusionAcrossThreads() throws Exception {
        String key = freshKey();
        int threads = 10;
        int incrementsEach = 5;
        int[] counter = {0}; // deliberately not thread-safe: only the lock protects it
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < incrementsEach; i++) {
                        try (LockHandle ignored = lock.lock(key, Duration.ofSeconds(30), Duration.ofSeconds(10))) {
                            int read = counter[0];
                            sleep(2); // widen the race window
                            counter[0] = read + 1;
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(counter[0]).isEqualTo(threads * incrementsEach);
    }
}
