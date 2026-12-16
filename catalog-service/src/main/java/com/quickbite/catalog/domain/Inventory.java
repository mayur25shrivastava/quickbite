package com.quickbite.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Stock of one menu item.
 *
 * <p>{@code availableQty} is what can still be reserved; {@code reservedQty} is held by open orders.
 * Moving stock only through {@link #tryReserve}, {@link #release} and {@link #commit} keeps
 * {@code available + reserved} constant until stock is actually sold ({@code commit}) or set by the owner.
 *
 * <p>{@code version} turns every update into "UPDATE ... WHERE item_id = ? AND version = ?": if another transaction
 * changed the row in the meantime, zero rows match and the update fails instead of overwriting (optimistic locking).
 */
@Entity
@Table(name = "inventory")
public class Inventory {

    @Id
    @Column(name = "item_id")
    private UUID itemId;

    @Column(name = "available_qty", nullable = false)
    private int availableQty;

    @Column(name = "reserved_qty", nullable = false)
    private int reservedQty;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Inventory() {
        // for JPA
    }

    public Inventory(UUID itemId, int availableQty) {
        if (availableQty < 0) {
            throw new IllegalArgumentException("Stock cannot be negative");
        }
        this.itemId = itemId;
        this.availableQty = availableQty;
        this.reservedQty = 0;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    /** Moves {@code qty} from available to reserved. Returns false (and changes nothing) if there is not enough. */
    public boolean tryReserve(int qty) {
        requirePositive(qty);
        if (availableQty < qty) {
            return false;
        }
        availableQty -= qty;
        reservedQty += qty;
        return true;
    }

    /** Gives reserved stock back to available (order cancelled). */
    public void release(int qty) {
        requirePositive(qty);
        requireReserved(qty);
        reservedQty -= qty;
        availableQty += qty;
    }

    /** Consumes reserved stock (order fulfilled): it leaves the inventory for good. */
    public void commit(int qty) {
        requirePositive(qty);
        requireReserved(qty);
        reservedQty -= qty;
    }

    /** Sets the freely available quantity (owner restocks or corrects). Reserved stock is not touched. */
    public void setAvailableQty(int qty) {
        if (qty < 0) {
            throw new IllegalArgumentException("Stock cannot be negative");
        }
        this.availableQty = qty;
    }

    private static void requirePositive(int qty) {
        if (qty <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
    }

    private void requireReserved(int qty) {
        if (reservedQty < qty) {
            throw new IllegalStateException(
                    "Inconsistent stock for item " + itemId + ": only " + reservedQty + " reserved, tried to move " + qty);
        }
    }

    public UUID getItemId() {
        return itemId;
    }

    public int getAvailableQty() {
        return availableQty;
    }

    public int getReservedQty() {
        return reservedQty;
    }
}
