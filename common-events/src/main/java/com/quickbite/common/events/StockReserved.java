package com.quickbite.common.events;

import java.util.List;
import java.util.UUID;

/** Payload of {@code catalog.stock.reserved.v1}: stock is held for every item of the order. */
public record StockReserved(UUID orderId, List<Line> reservations) {

    public record Line(UUID itemId, int qty) {
    }
}
