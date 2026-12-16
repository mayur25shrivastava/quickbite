package com.quickbite.common.events;

import java.util.UUID;

/**
 * Compensation command on {@code order.saga.command.v1}: give the order's reserved stock back. Safe to send more than
 * once and safe when nothing was reserved. The catalog ALWAYS answers with {@code StockReleased} (its reason says
 * when there was nothing to release), so the orchestrator never waits for a reply that will not come.
 */
public record ReleaseStockCommand(UUID orderId, String reason) {
}
