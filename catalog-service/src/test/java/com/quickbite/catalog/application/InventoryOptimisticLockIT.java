package com.quickbite.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.catalog.api.dto.ItemQuantity;
import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.infrastructure.lock.DistributedLock;
import com.quickbite.catalog.infrastructure.lock.LockHandle;
import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.common.web.ApiException;
import java.util.ArrayList;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

/**
 * What if the Redis lock fails us (lease expired during a long pause, Redis failover)? Here the lock is replaced by one
 * that never excludes anybody, so every thread works on the same row at once and only optimistic locking
 * (the version column) plus the CHECK constraints stand between the data and corruption.
 *
 * <p>We do not assert how many reservations win (retries are limited, so a few may give up with 409). We assert the
 * invariants that must hold no matter what: no overselling, no negative stock, no lost updates.
 */
@TestPropertySource(properties = "app.inventory.max-retries=500")
class InventoryOptimisticLockIT extends AbstractCatalogIT {

    /** A "lock" that lets everybody in, as if every lease had expired. */
    @TestConfiguration
    static class NoLockConfig {
        @Bean
        @Primary
        DistributedLock lockThatExcludesNobody() {
            return (key, lease) -> {
                LockHandle handle = () -> { };
                return Optional.of(handle);
            };
        }
    }

    @Autowired
    private InventoryService inventoryService;

    @Test
    void invariantsHoldWithoutAnyLock() throws Exception {
        UUID itemId = newItem(10);
        int threads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<ApiException> failures = new ArrayList<>();
        int successes = 0;
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ApiException>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                UUID orderId = UUID.randomUUID();
                futures.add(pool.submit(() -> {
                    go.await();
                    try {
                        inventoryService.reserve(orderId, List.of(new ItemQuantity(itemId, 1)));
                        return null;
                    } catch (ApiException e) {
                        return e;
                    }
                }));
            }
            go.countDown();
            for (Future<ApiException> future : futures) {
                ApiException error = future.get(120, TimeUnit.SECONDS);
                if (error == null) {
                    successes++;
                } else {
                    failures.add(error);
                }
            }
        } finally {
            pool.shutdownNow();
        }

        Inventory inventory = inventoryOf(itemId);
        assertThat(successes).as("never more winners than stock").isBetween(1, 10);
        assertThat(inventory.getAvailableQty()).as("never negative").isGreaterThanOrEqualTo(0);
        assertThat(inventory.getReservedQty()).as("no lost update: every winner is counted").isEqualTo(successes);
        assertThat(inventory.getAvailableQty() + inventory.getReservedQty()).as("stock is conserved").isEqualTo(10);
        assertThat(failures).allSatisfy(
                failure -> assertThat(failure.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }
}
