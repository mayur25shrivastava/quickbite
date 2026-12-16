package com.quickbite.catalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.catalog.api.dto.ItemQuantity;
import com.quickbite.catalog.api.dto.ReservationResponse;
import com.quickbite.catalog.api.dto.StockResponse;
import com.quickbite.catalog.config.InventoryProperties;
import com.quickbite.catalog.domain.Inventory;
import com.quickbite.catalog.domain.InventoryRepository;
import com.quickbite.catalog.domain.ReservationStatus;
import com.quickbite.catalog.domain.StockReservation;
import com.quickbite.catalog.domain.StockReservationRepository;
import com.quickbite.catalog.support.InMemoryDistributedLock;
import com.quickbite.common.web.ApiException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** Reservation logic with the database mocked and an in-memory lock: no Spring, no containers. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InventoryServiceTest {

    /** Runs the callback immediately, like a transaction that always commits. */
    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    private static final UUID ITEM_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID ITEM_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Mock
    private InventoryRepository inventories;

    @Mock
    private StockReservationRepository reservations;

    private InMemoryDistributedLock lock;
    private InventoryService service;
    private UUID orderId;

    @BeforeEach
    void setUp() {
        lock = new InMemoryDistributedLock();
        orderId = UUID.randomUUID();
        InventoryProperties properties = new InventoryProperties(Duration.ofSeconds(1), Duration.ofSeconds(5), 3);
        service = new InventoryService(inventories, reservations, lock, new PassThroughTx(), properties);
        when(reservations.findByOrderIdAndItemId(any(), any())).thenReturn(Optional.empty());
        when(reservations.save(any(StockReservation.class))).thenAnswer(call -> call.getArgument(0));
    }

    private Inventory stockOf(UUID itemId, int available) {
        Inventory inventory = new Inventory(itemId, available);
        when(inventories.findById(itemId)).thenReturn(Optional.of(inventory));
        return inventory;
    }

    private static StockReservation reservation(UUID orderId, UUID itemId, int qty, ReservationStatus status) {
        StockReservation reservation = new StockReservation(orderId, itemId, qty);
        reservation.setStatus(status);
        return reservation;
    }

    // ------------------------------------------------------------------ reserve

    @Test
    void reserveTakesStockAndRecordsTheReservation() {
        Inventory a = stockOf(ITEM_A, 10);

        ReservationResponse response = service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 3)));

        assertThat(a.getAvailableQty()).isEqualTo(7);
        assertThat(a.getReservedQty()).isEqualTo(3);
        assertThat(response.orderId()).isEqualTo(orderId);
        assertThat(response.items()).containsExactly(
                new ReservationResponse.Line(ITEM_A, 3, ReservationStatus.RESERVED));
        assertThat(lock.acquisitionOrder()).containsExactly("inventory:" + ITEM_A);
        assertThat(lock.heldCount()).as("lock released").isZero();
    }

    @Test
    void insufficientStockIsAConflictAndSavesNothing() {
        Inventory a = stockOf(ITEM_A, 2);

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 3))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(a.getAvailableQty()).isEqualTo(2);
        assertThat(a.getReservedQty()).isZero();
        verify(reservations, never()).save(any());
        assertThat(lock.heldCount()).as("lock released after failure").isZero();
    }

    @Test
    void reservingTheSameOrderAgainIsIdempotent() {
        // State after a first call reserved 3 of 10: 7 available (the reservation row exists already).
        Inventory a = stockOf(ITEM_A, 7);
        when(reservations.findByOrderIdAndItemId(orderId, ITEM_A))
                .thenReturn(Optional.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RESERVED)));

        ReservationResponse response = service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 3)));

        assertThat(response.items()).containsExactly(
                new ReservationResponse.Line(ITEM_A, 3, ReservationStatus.RESERVED));
        assertThat(a.getAvailableQty()).as("stock untouched by the repeat").isEqualTo(7);
        verify(reservations, never()).save(any());
        verify(inventories, never()).findById(any());
    }

    @Test
    void sameOrderWithADifferentQuantityIsAConflict() {
        stockOf(ITEM_A, 10);
        when(reservations.findByOrderIdAndItemId(orderId, ITEM_A))
                .thenReturn(Optional.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RESERVED)));

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 5))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void reservingAnAlreadyReleasedOrderIsAConflict() {
        stockOf(ITEM_A, 10);
        when(reservations.findByOrderIdAndItemId(orderId, ITEM_A))
                .thenReturn(Optional.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RELEASED)));

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 3))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void unknownItemIsNotFound() {
        when(inventories.findById(ITEM_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 1))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void sameItemListedTwiceIsAddedUp() {
        Inventory a = stockOf(ITEM_A, 10);

        ReservationResponse response = service.reserve(
                orderId, List.of(new ItemQuantity(ITEM_A, 2), new ItemQuantity(ITEM_A, 3)));

        assertThat(response.items()).hasSize(1);
        assertThat(response.items().get(0).qty()).isEqualTo(5);
        assertThat(a.getReservedQty()).isEqualTo(5);
        verify(reservations, times(1)).save(any(StockReservation.class));
    }

    @Test
    void locksAreTakenInAscendingItemOrderWhateverTheRequestOrder() {
        stockOf(ITEM_A, 10);
        stockOf(ITEM_B, 10);

        service.reserve(orderId, List.of(new ItemQuantity(ITEM_B, 1), new ItemQuantity(ITEM_A, 1)));

        assertThat(lock.acquisitionOrder()).containsExactly("inventory:" + ITEM_A, "inventory:" + ITEM_B);
        assertThat(lock.heldCount()).isZero();
    }

    @Test
    void retriesAfterAnOptimisticLockFailureAndThenSucceeds() {
        Inventory a = stockOf(ITEM_A, 10);
        when(reservations.findByOrderIdAndItemId(orderId, ITEM_A))
                .thenThrow(new OptimisticLockingFailureException("someone else wrote"))
                .thenReturn(Optional.empty());

        ReservationResponse response = service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 2)));

        assertThat(response.items()).hasSize(1);
        assertThat(a.getReservedQty()).isEqualTo(2);
        verify(reservations, times(2)).findByOrderIdAndItemId(orderId, ITEM_A);
    }

    @Test
    void givesUpWithAConflictWhenRetriesAreExhausted() {
        stockOf(ITEM_A, 10);
        when(reservations.findByOrderIdAndItemId(orderId, ITEM_A))
                .thenThrow(new OptimisticLockingFailureException("always"));

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 2))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        verify(reservations, times(3)).findByOrderIdAndItemId(orderId, ITEM_A); // maxRetries = 3
        assertThat(lock.heldCount()).isZero();
    }

    @Test
    void lockServiceOutageFailsFastWithoutTouchingTheDatabase() {
        lock.setFailAll(true);

        assertThatThrownBy(() -> service.reserve(orderId, List.of(new ItemQuantity(ITEM_A, 1))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        verify(inventories, never()).findById(any());
        verify(reservations, never()).save(any());
    }

    // ------------------------------------------------------------------ release / commit

    @Test
    void releaseGivesStockBackAndMarksTheReservation() {
        Inventory a = stockOf(ITEM_A, 10);
        a.tryReserve(3);
        List<StockReservation> held = new ArrayList<>(
                List.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RESERVED)));
        when(reservations.findByOrderId(orderId)).thenReturn(held);

        ReservationResponse response = service.release(orderId);

        assertThat(a.getAvailableQty()).isEqualTo(10);
        assertThat(a.getReservedQty()).isZero();
        assertThat(response.items()).extracting(ReservationResponse.Line::status)
                .containsExactly(ReservationStatus.RELEASED);
        assertThat(lock.heldCount()).isZero();
    }

    @Test
    void releaseTwiceChangesStockOnlyOnce() {
        Inventory a = stockOf(ITEM_A, 10);
        a.tryReserve(3);
        List<StockReservation> held = new ArrayList<>(
                List.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RESERVED)));
        when(reservations.findByOrderId(orderId)).thenReturn(held);

        service.release(orderId);
        ReservationResponse second = service.release(orderId);

        assertThat(a.getAvailableQty()).isEqualTo(10);
        assertThat(a.getReservedQty()).isZero();
        assertThat(second.items().get(0).status()).isEqualTo(ReservationStatus.RELEASED);
    }

    @Test
    void commitConsumesReservedStockAndIsIdempotent() {
        Inventory a = stockOf(ITEM_A, 10);
        a.tryReserve(3);
        List<StockReservation> held = new ArrayList<>(
                List.of(reservation(orderId, ITEM_A, 3, ReservationStatus.RESERVED)));
        when(reservations.findByOrderId(orderId)).thenReturn(held);

        service.commit(orderId);
        ReservationResponse second = service.commit(orderId);

        assertThat(a.getAvailableQty()).isEqualTo(7);
        assertThat(a.getReservedQty()).isZero();
        assertThat(second.items().get(0).status()).isEqualTo(ReservationStatus.COMMITTED);
    }

    @Test
    void releaseAfterCommitIsAConflict() {
        stockOf(ITEM_A, 10);
        when(reservations.findByOrderId(orderId)).thenReturn(
                List.of(reservation(orderId, ITEM_A, 3, ReservationStatus.COMMITTED)));

        assertThatThrownBy(() -> service.release(orderId))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void releaseOrCommitOfAnUnknownOrderIsNotFoundAndTakesNoLock() {
        when(reservations.findByOrderId(orderId)).thenReturn(List.of());

        assertThatThrownBy(() -> service.release(orderId))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.commit(orderId))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(lock.acquisitionOrder()).isEmpty();
    }

    // ------------------------------------------------------------------ stock

    @Test
    void setStockUpdatesAvailableQuantity() {
        Inventory a = stockOf(ITEM_A, 1);

        StockResponse response = service.setStock(ITEM_A, 40);

        assertThat(a.getAvailableQty()).isEqualTo(40);
        assertThat(response).isEqualTo(new StockResponse(ITEM_A, 40, 0));
    }

    @Test
    void getStockOfUnknownItemIsNotFound() {
        when(inventories.findById(ITEM_A)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getStock(ITEM_A))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
