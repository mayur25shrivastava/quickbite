package com.quickbite.catalog.application;

import com.quickbite.catalog.api.dto.ItemQuantity;
import com.quickbite.catalog.api.dto.ReservationResponse;
import com.quickbite.catalog.api.dto.StockResponse;
import com.quickbite.catalog.config.InventoryProperties;
import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.domain.InventoryRepository;
import com.quickbite.catalog.domain.ReservationStatus;
import com.quickbite.catalog.domain.StockReservation;
import com.quickbite.catalog.domain.StockReservationRepository;
import com.quickbite.catalog.infrastructure.lock.DistributedLock;
import com.quickbite.catalog.infrastructure.lock.LockHandle;
import com.quickbite.common.web.ApiException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stock reservation, protected by two independent mechanisms.
 *
 * <ol>
 *   <li><b>A Redis lock per item</b> (outer layer). Callers touching the same item queue up instead of colliding.
 *       It keeps contention, and therefore retries, low.</li>
 *   <li><b>Optimistic locking</b> with a version column on the inventory row (inner layer). If two transactions read
 *       the same row and both try to write, the second UPDATE matches zero rows and fails, and we retry with fresh
 *       data. This is the layer that guarantees correctness, because a Redis lock can expire while its holder is still
 *       working (lease timeout, long pause).</li>
 *   <li>Underneath both, database CHECK constraints refuse negative stock.</li>
 * </ol>
 *
 * <p><b>Why this class is not {@code @Transactional}</b> and uses a {@link TransactionTemplate} instead: the lock must be
 * acquired <i>before</i> the transaction starts and released <i>after</i> it commits. With a transaction around the
 * whole method, the lock would be released before the commit, and a waiting caller could read the old stock. It also
 * means no database connection is held while waiting for a lock.
 */
@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryRepository inventories;
    private final StockReservationRepository reservations;
    private final DistributedLock lock;
    private final TransactionTemplate tx;
    private final InventoryProperties properties;

    public InventoryService(
            InventoryRepository inventories,
            StockReservationRepository reservations,
            DistributedLock lock,
            TransactionTemplate tx,
            InventoryProperties properties) {
        this.inventories = inventories;
        this.reservations = reservations;
        this.lock = lock;
        this.tx = tx;
        this.properties = properties;
    }

    /**
     * Reserves stock for every item of an order, all or nothing. Calling it again for the same order and quantities
     * changes nothing and returns the existing reservation (idempotent).
     *
     * @throws ApiException 404 unknown item; 409 not enough stock, or the order was already released/committed
     */
    public ReservationResponse reserve(UUID orderId, List<ItemQuantity> items) {
        // The same item listed twice is added up. A TreeMap gives one fixed order of items (see runLocked).
        TreeMap<UUID, Integer> wanted = new TreeMap<>();
        for (ItemQuantity item : items) {
            wanted.merge(item.itemId(), item.qty(), Integer::sum);
        }
        return runLocked(wanted.keySet(), () -> tx.execute(status -> doReserve(orderId, wanted)));
    }

    /** Gives the stock of an order back (order cancelled). Idempotent. 404 if the order has no reservations. */
    public ReservationResponse release(UUID orderId) {
        return finish(orderId, ReservationStatus.RELEASED);
    }

    /** Consumes the reserved stock of an order (order fulfilled). Idempotent. 404 if the order has no reservations. */
    public ReservationResponse commit(UUID orderId) {
        return finish(orderId, ReservationStatus.COMMITTED);
    }

    /** Sets the freely available quantity of one item (owner restocks or corrects). */
    public StockResponse setStock(UUID itemId, int quantity) {
        return runLocked(Set.of(itemId), () -> tx.execute(status -> {
            Inventory inventory = findInventory(itemId);
            inventory.setAvailableQty(quantity);
            return StockResponse.from(inventory);
        }));
    }

    public StockResponse getStock(UUID itemId) {
        return StockResponse.from(findInventory(itemId));
    }

    // ---------------------------------------------------------------- inside the transaction

    private ReservationResponse doReserve(UUID orderId, TreeMap<UUID, Integer> wanted) {
        List<StockReservation> result = new ArrayList<>();
        for (var entry : wanted.entrySet()) {
            UUID itemId = entry.getKey();
            int qty = entry.getValue();

            Optional<StockReservation> existing = reservations.findByOrderIdAndItemId(orderId, itemId);
            if (existing.isPresent()) {
                StockReservation reservation = existing.get();
                if (reservation.getStatus() != ReservationStatus.RESERVED) {
                    throw new ApiException(HttpStatus.CONFLICT, "Item " + itemId + " of order " + orderId
                            + " was already " + reservation.getStatus());
                }
                if (reservation.getQty() != qty) {
                    throw new ApiException(HttpStatus.CONFLICT,
                            "Order " + orderId + " already reserved item " + itemId + " with a different quantity");
                }
                result.add(reservation); // same request again: nothing to do
                continue;
            }

            Inventory inventory = findInventory(itemId);
            if (!inventory.tryReserve(qty)) {
                // Throwing rolls the whole transaction back, so items reserved earlier in this loop are undone too.
                throw new InsufficientStockException(itemId);
            }
            result.add(reservations.save(new StockReservation(orderId, itemId, qty)));
        }
        return ReservationResponse.of(orderId, result);
    }

    private ReservationResponse finish(UUID orderId, ReservationStatus target) {
        // Read once without a lock only to learn which items to lock; the real work re-reads inside the transaction.
        List<StockReservation> existing = reservations.findByOrderId(orderId);
        if (existing.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "No stock reservations for order " + orderId);
        }
        Set<UUID> itemIds = new HashSet<>();
        existing.forEach(r -> itemIds.add(r.getItemId()));
        return runLocked(itemIds, () -> tx.execute(status -> doFinish(orderId, target)));
    }

    private ReservationResponse doFinish(UUID orderId, ReservationStatus target) {
        List<StockReservation> all = reservations.findByOrderId(orderId);
        for (StockReservation reservation : all) {
            if (reservation.getStatus() == target) {
                continue; // already done: idempotent
            }
            if (reservation.getStatus() != ReservationStatus.RESERVED) {
                throw new ApiException(HttpStatus.CONFLICT, "Item " + reservation.getItemId() + " of order " + orderId
                        + " is already " + reservation.getStatus());
            }
            Inventory inventory = inventories.findById(reservation.getItemId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Missing inventory row for reserved item " + reservation.getItemId()));
            if (target == ReservationStatus.RELEASED) {
                inventory.release(reservation.getQty());
            } else {
                inventory.commit(reservation.getQty());
            }
            reservation.setStatus(target);
        }
        return ReservationResponse.of(orderId, all);
    }

    private Inventory findInventory(UUID itemId) {
        return inventories.findById(itemId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No stock record for item " + itemId));
    }

    // ---------------------------------------------------------------- locking and retrying

    /**
     * Takes the lock of every item, runs {@code work}, releases the locks.
     * Locks are always taken in ascending item-id order: if two orders share items {A, B}, both take A first, so
     * neither can hold B while waiting for A (no deadlock).
     */
    private <T> T runLocked(Collection<UUID> itemIds, Supplier<T> work) {
        List<String> keys = itemIds.stream().sorted().map(id -> "inventory:" + id).toList();
        try (LockHandle ignored = lock.lockAll(keys, properties.lockWait(), properties.lockLease())) {
            return retryOnConflict(work);
        }
    }

    /**
     * Runs {@code work} (one complete transaction) again if the database detected a concurrent change.
     * Each attempt is a new transaction, so it re-reads fresh data.
     */
    private <T> T retryOnConflict(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return work.get();
            } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
                // OptimisticLocking: someone changed the inventory row after we read it.
                // DataIntegrity: a concurrent request for the same order inserted its reservation first (the unique
                // constraint caught us); on retry we will find it and answer idempotently.
                if (attempt >= properties.maxRetries()) {
                    log.warn("Giving up after {} attempts: {}", attempt, e.getClass().getSimpleName());
                    throw new ApiException(HttpStatus.CONFLICT,
                            "Stock is being updated concurrently, please retry");
                }
                backOff(attempt);
            }
        }
    }

    private static void backOff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 5L * attempt + 2));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted while retrying, please retry");
        }
    }
}
