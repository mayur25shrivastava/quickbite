package com.quickbite.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.catalog.api.dto.ItemQuantity;
import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.domain.ReservationStatus;
import com.quickbite.catalog.domain.StockReservation;
import com.quickbite.catalog.domain.StockReservationRepository;
import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.common.web.ApiException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/**
 * The headline test of the inventory: many threads fight over little stock, with the real Redis lock, real optimistic
 * locking and a real PostgreSQL. The stock must never be oversold and never go negative.
 */
class InventoryConcurrencyIT extends AbstractCatalogIT {

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private StockReservationRepository reservationRepository;

    /** Outcome of one attempt: the order id, and null error when it succeeded. */
    private record Attempt(UUID orderId, ApiException error) {
        boolean succeeded() {
            return error == null;
        }
    }

    private static List<Attempt> runAll(List<Callable<Attempt>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Attempt>> futures = new ArrayList<>();
            for (Callable<Attempt> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(); // release all threads at the same moment
                    return task.call();
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Attempt> results = new ArrayList<>();
            for (Future<Attempt> future : futures) {
                results.add(future.get(120, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Attempt> reserveOne(UUID itemId) {
        UUID orderId = UUID.randomUUID();
        return () -> {
            try {
                inventoryService.reserve(orderId, List.of(new ItemQuantity(itemId, 1)));
                return new Attempt(orderId, null);
            } catch (ApiException e) {
                return new Attempt(orderId, e);
            }
        };
    }

    @Test
    void hundredThreadsCompeteForTenUnitsAndExactlyTenWin() throws Exception {
        UUID itemId = newItem(10);
        List<Callable<Attempt>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(reserveOne(itemId));
        }

        List<Attempt> results = runAll(tasks);

        List<Attempt> winners = results.stream().filter(Attempt::succeeded).toList();
        List<Attempt> losers = results.stream().filter(a -> !a.succeeded()).toList();
        assertThat(winners).as("successful reservations").hasSize(10);
        assertThat(losers).as("rejected reservations").hasSize(90);
        assertThat(losers).allSatisfy(loser -> {
            assertThat(loser.error().getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(loser.error().getMessage()).contains("Insufficient stock");
        });

        Inventory inventory = inventoryOf(itemId);
        assertThat(inventory.getAvailableQty()).isZero();
        assertThat(inventory.getReservedQty()).isEqualTo(10);
        for (Attempt winner : winners) {
            List<StockReservation> rows = reservationRepository.findByOrderId(winner.orderId());
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).getStatus()).isEqualTo(ReservationStatus.RESERVED);
        }
        for (Attempt loser : losers) {
            assertThat(reservationRepository.findByOrderId(loser.orderId())).isEmpty();
        }
    }

    @Test
    void ordersLockingTheSameTwoItemsInOppositeOrderDoNotDeadlock() throws Exception {
        UUID restaurantId = newRestaurant(UUID.randomUUID());
        UUID itemA = newItemIn(restaurantId, 50);
        UUID itemB = newItemIn(restaurantId, 50);
        List<Callable<Attempt>> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            UUID orderId = UUID.randomUUID();
            List<ItemQuantity> items = (i % 2 == 0)
                    ? List.of(new ItemQuantity(itemA, 1), new ItemQuantity(itemB, 1))
                    : List.of(new ItemQuantity(itemB, 1), new ItemQuantity(itemA, 1));
            tasks.add(() -> {
                try {
                    inventoryService.reserve(orderId, items);
                    return new Attempt(orderId, null);
                } catch (ApiException e) {
                    return new Attempt(orderId, e);
                }
            });
        }

        List<Attempt> results = runAll(tasks);

        assertThat(results).allMatch(Attempt::succeeded);
        assertThat(inventoryOf(itemA).getReservedQty()).isEqualTo(40);
        assertThat(inventoryOf(itemA).getAvailableQty()).isEqualTo(10);
        assertThat(inventoryOf(itemB).getReservedQty()).isEqualTo(40);
        assertThat(inventoryOf(itemB).getAvailableQty()).isEqualTo(10);
    }

    @Test
    void allOrNothingHoldsUnderConcurrency() throws Exception {
        UUID restaurantId = newRestaurant(UUID.randomUUID());
        UUID plenty = newItemIn(restaurantId, 1000);
        UUID scarce = newItemIn(restaurantId, 5);
        List<Callable<Attempt>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            UUID orderId = UUID.randomUUID();
            List<ItemQuantity> items = List.of(new ItemQuantity(plenty, 1), new ItemQuantity(scarce, 1));
            tasks.add(() -> {
                try {
                    inventoryService.reserve(orderId, items);
                    return new Attempt(orderId, null);
                } catch (ApiException e) {
                    return new Attempt(orderId, e);
                }
            });
        }

        List<Attempt> results = runAll(tasks);

        long winners = results.stream().filter(Attempt::succeeded).count();
        assertThat(winners).isEqualTo(5);
        // The plenty item must have been reserved exactly as often as the scarce one: failed orders rolled back.
        assertThat(inventoryOf(plenty).getReservedQty()).isEqualTo(5);
        assertThat(inventoryOf(plenty).getAvailableQty()).isEqualTo(995);
        assertThat(inventoryOf(scarce).getReservedQty()).isEqualTo(5);
        assertThat(inventoryOf(scarce).getAvailableQty()).isZero();
    }

    @Test
    void sameOrderSentTwentyTimesAtOnceReservesOnlyOnce() throws Exception {
        UUID itemId = newItem(5);
        UUID orderId = UUID.randomUUID();
        List<Callable<Attempt>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> {
                try {
                    inventoryService.reserve(orderId, List.of(new ItemQuantity(itemId, 1)));
                    return new Attempt(orderId, null);
                } catch (ApiException e) {
                    return new Attempt(orderId, e);
                }
            });
        }

        List<Attempt> results = runAll(tasks);

        assertThat(results).as("retries of the same order are all answered successfully").allMatch(Attempt::succeeded);
        assertThat(reservationRepository.findByOrderId(orderId)).hasSize(1);
        assertThat(inventoryOf(itemId).getReservedQty()).isEqualTo(1);
        assertThat(inventoryOf(itemId).getAvailableQty()).isEqualTo(4);
    }

    @Test
    void releasedStockCanBeReservedAgain() {
        UUID itemId = newItem(1);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        inventoryService.reserve(first, List.of(new ItemQuantity(itemId, 1)));
        assertThat(Collections.singletonList(tryReserve(second, itemId)))
                .as("no stock left for the second order").containsExactly(false);

        inventoryService.release(first);

        assertThat(tryReserve(second, itemId)).isTrue();
        assertThat(inventoryOf(itemId).getAvailableQty()).isZero();
        assertThat(inventoryOf(itemId).getReservedQty()).isEqualTo(1);
    }

    private boolean tryReserve(UUID orderId, UUID itemId) {
        try {
            inventoryService.reserve(orderId, List.of(new ItemQuantity(itemId, 1)));
            return true;
        } catch (ApiException e) {
            return false;
        }
    }
}
