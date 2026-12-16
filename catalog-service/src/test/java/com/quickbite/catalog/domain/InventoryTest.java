package com.quickbite.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class InventoryTest {

    private static Inventory stock(int available) {
        return new Inventory(UUID.randomUUID(), available);
    }

    @Test
    void reserveMovesStockFromAvailableToReserved() {
        Inventory inventory = stock(10);

        assertThat(inventory.tryReserve(4)).isTrue();

        assertThat(inventory.getAvailableQty()).isEqualTo(6);
        assertThat(inventory.getReservedQty()).isEqualTo(4);
    }

    @Test
    void reserveExactlyAllStockWorks() {
        Inventory inventory = stock(3);

        assertThat(inventory.tryReserve(3)).isTrue();

        assertThat(inventory.getAvailableQty()).isZero();
        assertThat(inventory.getReservedQty()).isEqualTo(3);
    }

    @Test
    void reserveMoreThanAvailableChangesNothing() {
        Inventory inventory = stock(2);

        assertThat(inventory.tryReserve(3)).isFalse();

        assertThat(inventory.getAvailableQty()).isEqualTo(2);
        assertThat(inventory.getReservedQty()).isZero();
    }

    @Test
    void releaseReturnsStockToAvailable() {
        Inventory inventory = stock(10);
        inventory.tryReserve(4);

        inventory.release(4);

        assertThat(inventory.getAvailableQty()).isEqualTo(10);
        assertThat(inventory.getReservedQty()).isZero();
    }

    @Test
    void commitConsumesReservedStockForGood() {
        Inventory inventory = stock(10);
        inventory.tryReserve(4);

        inventory.commit(4);

        assertThat(inventory.getAvailableQty()).isEqualTo(6);
        assertThat(inventory.getReservedQty()).isZero();
    }

    @Test
    void releasingOrCommittingMoreThanReservedIsAnInconsistencyError() {
        Inventory inventory = stock(10);
        inventory.tryReserve(2);

        assertThatThrownBy(() -> inventory.release(3)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> inventory.commit(3)).isInstanceOf(IllegalStateException.class);
        assertThat(inventory.getReservedQty()).isEqualTo(2);
        assertThat(inventory.getAvailableQty()).isEqualTo(8);
    }

    @Test
    void quantitiesMustBePositive() {
        Inventory inventory = stock(10);

        assertThatThrownBy(() -> inventory.tryReserve(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inventory.tryReserve(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inventory.release(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inventory.commit(-5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void setAvailableDoesNotTouchReservedStock() {
        Inventory inventory = stock(10);
        inventory.tryReserve(4);

        inventory.setAvailableQty(50);

        assertThat(inventory.getAvailableQty()).isEqualTo(50);
        assertThat(inventory.getReservedQty()).isEqualTo(4);
    }

    @Test
    void negativeStockIsRejected() {
        assertThatThrownBy(() -> new Inventory(UUID.randomUUID(), -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> stock(1).setAvailableQty(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void availablePlusReservedIsConstantUntilCommit() {
        Inventory inventory = stock(10);
        inventory.tryReserve(3);
        inventory.tryReserve(2);
        inventory.release(2);

        assertThat(inventory.getAvailableQty() + inventory.getReservedQty()).isEqualTo(10);
    }
}
