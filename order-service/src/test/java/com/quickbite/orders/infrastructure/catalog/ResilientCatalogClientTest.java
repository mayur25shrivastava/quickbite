package com.quickbite.orders.infrastructure.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.orders.config.ResilienceConfig;
import com.quickbite.orders.config.ResilienceProperties;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Unit tests with a fake catalog: no Spring, no network. The real Resilience4j objects are built by ResilienceConfig. */
class ResilientCatalogClientTest {

    private static final UUID ID = UUID.randomUUID();

    /** A catalog whose behaviour the test controls. */
    static class FakeCatalog implements CatalogClient {
        final AtomicInteger calls = new AtomicInteger();
        volatile int failFirst;          // fail this many calls, then succeed
        volatile boolean alwaysFail;
        volatile boolean notFound;
        volatile CountDownLatch block;   // if set, calls wait on it

        @Override
        public Optional<RestaurantInfo> findRestaurant(UUID restaurantId) {
            int n = calls.incrementAndGet();
            if (block != null) {
                try {
                    block.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (alwaysFail || n <= failFirst) {
                throw new CatalogUnavailableException(new RuntimeException("boom"));
            }
            return notFound ? Optional.empty() : Optional.of(new RestaurantInfo(restaurantId, "R", true));
        }

        @Override
        public Optional<List<MenuItemInfo>> findMenu(UUID restaurantId) {
            return Optional.of(List.of());
        }
    }

    private final FakeCatalog fake = new FakeCatalog();

    private ResilienceProperties props(int attempts, int window, int minCalls, int maxConcurrent, Duration open) {
        return new ResilienceProperties(attempts, Duration.ofMillis(1), 50, window, minCalls, open, 2, maxConcurrent);
    }

    private ResilientCatalogClient clientWith(ResilienceProperties p, CircuitBreaker[] breakerOut) {
        ResilienceConfig config = new ResilienceConfig();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CircuitBreaker breaker = config.catalogCircuitBreaker(config.circuitBreakerRegistry(meters), p);
        Retry retry = config.catalogRetry(config.retryRegistry(meters), p);
        Bulkhead bulkhead = config.catalogBulkhead(config.bulkheadRegistry(meters), p);
        breakerOut[0] = breaker;
        return new ResilientCatalogClient(new DelegatingRest(fake), retry, breaker, bulkhead);
    }

    /** ResilientCatalogClient wants the concrete RestCatalogClient type; this adapts the fake to it. */
    static class DelegatingRest extends RestCatalogClient {
        private final CatalogClient target;

        DelegatingRest(CatalogClient target) {
            super(null);
            this.target = target;
        }

        @Override
        public Optional<RestaurantInfo> findRestaurant(UUID id) {
            return target.findRestaurant(id);
        }

        @Override
        public Optional<List<MenuItemInfo>> findMenu(UUID id) {
            return target.findMenu(id);
        }
    }

    @Test
    void retriesATemporaryFailureAndSucceeds() {
        fake.failFirst = 2;
        ResilientCatalogClient client = clientWith(props(3, 100, 100, 10, Duration.ofSeconds(10)), new CircuitBreaker[1]);

        assertThat(client.findRestaurant(ID)).isPresent();
        assertThat(fake.calls.get()).isEqualTo(3);
    }

    @Test
    void givesUpAfterTheConfiguredAttempts() {
        fake.alwaysFail = true;
        ResilientCatalogClient client = clientWith(props(3, 100, 100, 10, Duration.ofSeconds(10)), new CircuitBreaker[1]);

        assertThatThrownBy(() -> client.findRestaurant(ID)).isInstanceOf(CatalogUnavailableException.class);
        assertThat(fake.calls.get()).isEqualTo(3);
    }

    @Test
    void notFoundIsNotRetriedAndNotCountedAsFailure() {
        fake.notFound = true;
        CircuitBreaker[] breaker = new CircuitBreaker[1];
        ResilientCatalogClient client = clientWith(props(3, 10, 5, 10, Duration.ofSeconds(10)), breaker);

        for (int i = 0; i < 20; i++) {
            assertThat(client.findRestaurant(ID)).isEmpty();
        }

        assertThat(fake.calls.get()).isEqualTo(20);   // one call each: no retries
        assertThat(breaker[0].getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker[0].getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void breakerOpensAfterRepeatedFailuresAndThenRejectsWithoutCallingTheCatalog() {
        fake.alwaysFail = true;
        CircuitBreaker[] breaker = new CircuitBreaker[1];
        ResilientCatalogClient client = clientWith(props(1, 4, 4, 10, Duration.ofSeconds(60)), breaker);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.findRestaurant(ID)).isInstanceOf(CatalogUnavailableException.class);
        }
        assertThat(breaker[0].getState()).isEqualTo(CircuitBreaker.State.OPEN);

        int callsBefore = fake.calls.get();
        assertThatThrownBy(() -> client.findRestaurant(ID)).isInstanceOf(CatalogUnavailableException.class);
        assertThat(fake.calls.get()).isEqualTo(callsBefore);   // rejected at the breaker, catalog untouched
    }

    @Test
    void breakerRecoversThroughHalfOpenWhenTheCatalogIsBack() throws Exception {
        fake.alwaysFail = true;
        CircuitBreaker[] breaker = new CircuitBreaker[1];
        ResilientCatalogClient client = clientWith(props(1, 4, 4, 10, Duration.ofMillis(100)), breaker);
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.findRestaurant(ID)).isInstanceOf(CatalogUnavailableException.class);
        }
        assertThat(breaker[0].getState()).isEqualTo(CircuitBreaker.State.OPEN);

        fake.alwaysFail = false;
        Thread.sleep(200);   // longer than the open duration; the next call moves it to half-open

        assertThat(client.findRestaurant(ID)).isPresent();
        assertThat(client.findRestaurant(ID)).isPresent();   // 2 successful trial calls (permitted in half-open)
        assertThat(breaker[0].getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void fullBulkheadRejectsImmediately() throws Exception {
        fake.block = new CountDownLatch(1);
        ResilientCatalogClient client = clientWith(props(1, 100, 100, 1, Duration.ofSeconds(10)), new CircuitBreaker[1]);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Optional<RestaurantInfo>> first = pool.submit(() -> client.findRestaurant(ID));
            long deadline = System.currentTimeMillis() + 3000;
            while (fake.calls.get() == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(5);
            }

            // The only slot is taken by the blocked call: the second call must fail at once.
            assertThatThrownBy(() -> client.findRestaurant(ID)).isInstanceOf(CatalogUnavailableException.class);
            assertThat(fake.calls.get()).isEqualTo(1);

            fake.block.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS)).isPresent();
        } finally {
            fake.block.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void registriesAreUsableFromTheConfigClass() {
        ResilienceConfig config = new ResilienceConfig();
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        CircuitBreakerRegistry cb = config.circuitBreakerRegistry(meters);
        BulkheadRegistry bh = config.bulkheadRegistry(meters);
        RetryRegistry rt = config.retryRegistry(meters);
        assertThat(cb).isNotNull();
        assertThat(bh).isNotNull();
        assertThat(rt).isNotNull();
    }
}
