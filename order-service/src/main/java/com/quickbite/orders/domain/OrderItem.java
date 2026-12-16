package com.quickbite.orders.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import java.util.UUID;

/** One line of an order, with the name and price as they were when the order was placed. */
@Embeddable
public class OrderItem {

    @Column(name = "item_id", nullable = false)
    private UUID itemId;

    @Column(name = "name_snapshot", nullable = false, length = 100)
    private String name;

    @Column(name = "qty", nullable = false)
    private int qty;

    @Column(name = "unit_price", nullable = false)
    private BigDecimal unitPrice;

    protected OrderItem() {
        // for JPA
    }

    public OrderItem(UUID itemId, String name, int qty, BigDecimal unitPrice) {
        if (qty <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        if (unitPrice.signum() < 0) {
            throw new IllegalArgumentException("Price cannot be negative");
        }
        this.itemId = itemId;
        this.name = name;
        this.qty = qty;
        this.unitPrice = unitPrice;
    }

    public BigDecimal lineTotal() {
        return unitPrice.multiply(BigDecimal.valueOf(qty));
    }

    public UUID getItemId() {
        return itemId;
    }

    public String getName() {
        return name;
    }

    public int getQty() {
        return qty;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }
}
