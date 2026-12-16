package com.quickbite.common.events;

import java.util.List;
import java.util.UUID;

/** Payload of {@code catalog.stock.rejected.v1}: the order could not be reserved; nothing was held. */
public record StockRejected(UUID orderId, String reason, List<UUID> unavailableItems) {
}
