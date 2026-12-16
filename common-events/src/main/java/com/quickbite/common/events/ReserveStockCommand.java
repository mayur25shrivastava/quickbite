package com.quickbite.common.events;

import java.util.List;
import java.util.UUID;

/**
 * Command on {@code order.saga.command.v1}, sent by the order orchestrator to the catalog: hold stock for every item.
 * The catalog answers with {@code StockReserved} or {@code StockRejected}.
 */
public record ReserveStockCommand(UUID orderId, List<Line> items) {

    public record Line(UUID itemId, int qty) {
    }
}
