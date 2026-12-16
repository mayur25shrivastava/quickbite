package com.quickbite.catalog.infrastructure.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.catalog.config.CacheProperties;
import com.quickbite.catalog.support.InMemoryCacheStore;
import com.quickbite.catalog.support.InMemoryDistributedLock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CacheServiceTest {

    record Dto(String name, int count) {
    }

    private static final TypeReference<Dto> TYPE = new TypeReference<>() {
    };
    private static final String KEY = "catalog:restaurant:1";
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final Duration NEGATIVE_TTL = Duration.ofSeconds(30);

    private InMemoryCacheStore store;
    private InMemoryDistributedLock lock;
    private SimpleMeterRegistry meters;
    private CacheService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryCacheStore();
        lock = new InMemoryDistributedLock();
        meters = new SimpleMeterRegistry();
        // loadWait 2s: long enough for the stampede test's slow loader, short enough to keep a failing test quick.
        CacheProperties properties = new CacheProperties(
                TTL, Duration.ofMinutes(5), NEGATIVE_TTL, Duration.ofSeconds(5), Duration.ofSeconds(2));
        service = new CacheService(store, lock, new ObjectMapper(), properties, meters);
    }

    private double count(String result) {
        var counter = meters.find("cache.requests").tag("result", result).counter();
        return counter == null ? 0 : counter.count();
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
    void firstReadIsAMissThatLoadsAndStores() {
        AtomicInteger loads = new AtomicInteger();

        CachedValue<Dto> result = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("pizza", 3);
        });

        assertThat(result.outcome()).isEqualTo(CacheOutcome.MISS);
        assertThat(result.value()).isEqualTo(new Dto("pizza", 3));
        assertThat(loads).hasValue(1);
        assertThat(store.rawValue(KEY)).isPresent();
        assertThat(count("miss")).isEqualTo(1);
    }

    @Test
    void secondReadIsAHitAndDoesNotLoad() {
        AtomicInteger loads = new AtomicInteger();
        service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("pizza", 3);
        });

        CachedValue<Dto> second = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("other", 9);
        });

        assertThat(second.outcome()).isEqualTo(CacheOutcome.HIT);
        assertThat(second.value()).isEqualTo(new Dto("pizza", 3));
        assertThat(loads).hasValue(1);
        assertThat(count("hit")).isEqualTo(1);
    }

    @Test
    void storedTtlHasTenPercentJitterAtMost() {
        service.get(KEY, TYPE, TTL, () -> new Dto("a", 1));

        long millis = store.ttlOf(KEY).toMillis();
        assertThat(millis).isBetween(TTL.toMillis() * 9 / 10, TTL.toMillis() * 11 / 10);
    }

    @Test
    void notFoundIsCachedAsMarkerWithTheShortTtl() {
        AtomicInteger loads = new AtomicInteger();

        CachedValue<Dto> first = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return null;
        });
        CachedValue<Dto> second = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return null;
        });

        assertThat(first.value()).isNull();
        assertThat(first.outcome()).isEqualTo(CacheOutcome.MISS);
        assertThat(second.value()).isNull();
        assertThat(second.outcome()).isEqualTo(CacheOutcome.HIT);
        assertThat(loads).hasValue(1);
        assertThat(store.rawValue(KEY)).contains(CacheService.NULL_MARKER);
        assertThat(store.ttlOf(KEY).toMillis())
                .isBetween(NEGATIVE_TTL.toMillis() * 9 / 10, NEGATIVE_TTL.toMillis() * 11 / 10);
    }

    @Test
    void corruptEntryIsTreatedAsMissAndOverwritten() {
        store.putRaw(KEY, "{this is not json");

        CachedValue<Dto> result = service.get(KEY, TYPE, TTL, () -> new Dto("fresh", 1));

        assertThat(result.outcome()).isEqualTo(CacheOutcome.MISS);
        assertThat(result.value()).isEqualTo(new Dto("fresh", 1));
        assertThat(store.rawValue(KEY).orElseThrow()).contains("fresh");
    }

    @Test
    void storeOutageFallsBackToTheLoader() {
        store.setFailAll(true);
        AtomicInteger loads = new AtomicInteger();

        CachedValue<Dto> result = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("db", 1);
        });

        assertThat(result.outcome()).isEqualTo(CacheOutcome.BYPASS);
        assertThat(result.value()).isEqualTo(new Dto("db", 1));
        assertThat(loads).hasValue(1);
        assertThat(count("bypass")).isEqualTo(1);
    }

    @Test
    void lockServiceOutageFallsBackToTheLoader() {
        lock.setFailAll(true);
        AtomicInteger loads = new AtomicInteger();

        CachedValue<Dto> result = service.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("db", 1);
        });

        assertThat(result.outcome()).isEqualTo(CacheOutcome.BYPASS);
        assertThat(loads).hasValue(1);
    }

    @Test
    void failingToStoreDoesNotFailTheRead() {
        store.setFailPuts(true);

        CachedValue<Dto> result = service.get(KEY, TYPE, TTL, () -> new Dto("db", 1));

        assertThat(result.outcome()).isEqualTo(CacheOutcome.MISS);
        assertThat(result.value()).isEqualTo(new Dto("db", 1));
        assertThat(store.rawValue(KEY)).isEmpty();
    }

    @Test
    void loaderExceptionPropagatesAndReleasesTheLoadLock() {
        assertThatThrownBy(() -> service.get(KEY, TYPE, TTL, () -> {
            throw new IllegalStateException("db down");
        })).isInstanceOf(IllegalStateException.class).hasMessage("db down");

        assertThat(lock.heldCount()).isZero();
        assertThat(store.rawValue(KEY)).isEmpty();
    }

    @Test
    void loadLockIsReleasedAfterASuccessfulLoad() {
        service.get(KEY, TYPE, TTL, () -> new Dto("a", 1));

        assertThat(lock.heldCount()).isZero();
        assertThat(lock.acquisitionOrder()).containsExactly("cache:" + KEY);
    }

    @Test
    void waiterThatTimesOutLoadsForItself() {
        CacheProperties shortWait = new CacheProperties(
                TTL, Duration.ofMinutes(5), NEGATIVE_TTL, Duration.ofSeconds(5), Duration.ofMillis(100));
        CacheService impatient = new CacheService(store, lock, new ObjectMapper(), shortWait, meters);
        // Someone else "is loading" and never finishes.
        assertThat(lock.tryLock("cache:" + KEY, Duration.ofSeconds(5))).isPresent();
        AtomicInteger loads = new AtomicInteger();

        CachedValue<Dto> result = impatient.get(KEY, TYPE, TTL, () -> {
            loads.incrementAndGet();
            return new Dto("self", 1);
        });

        assertThat(result.outcome()).isEqualTo(CacheOutcome.MISS);
        assertThat(result.value()).isEqualTo(new Dto("self", 1));
        assertThat(loads).hasValue(1);
    }

    @Test
    void stampedeOfTwentyConcurrentReadersLoadsOnce() throws Exception {
        int threads = 20;
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<CachedValue<Dto>>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return service.get(KEY, TYPE, TTL, () -> {
                        loads.incrementAndGet();
                        sleep(200); // a slow database call: everyone else must wait for this one
                        return new Dto("hot", 1);
                    });
                }));
            }
            start.countDown();

            int misses = 0;
            for (Future<CachedValue<Dto>> future : futures) {
                CachedValue<Dto> result = future.get(10, TimeUnit.SECONDS);
                assertThat(result.value()).isEqualTo(new Dto("hot", 1));
                if (result.outcome() == CacheOutcome.MISS) {
                    misses++;
                }
            }

            assertThat(loads).hasValue(1);
            assertThat(misses).isEqualTo(1);
            assertThat(lock.heldCount()).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void jitterStaysWithinTenPercent() {
        Duration base = Duration.ofMinutes(10);
        for (int i = 0; i < 2000; i++) {
            long millis = CacheService.withJitter(base).toMillis();
            assertThat(millis).isBetween(base.toMillis() * 9 / 10, base.toMillis() * 11 / 10);
        }
    }

    @Test
    void jitterActuallyVaries() {
        Duration base = Duration.ofMinutes(10);
        long distinct = java.util.stream.IntStream.range(0, 200)
                .mapToObj(i -> CacheService.withJitter(base).toMillis())
                .distinct()
                .count();
        assertThat(distinct).isGreaterThan(10);
    }

    @Test
    void tinyTtlIsLeftAlone() {
        assertThat(CacheService.withJitter(Duration.ofMillis(5))).isEqualTo(Duration.ofMillis(5));
    }
}
