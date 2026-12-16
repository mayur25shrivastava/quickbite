package com.quickbite.common.events;

import java.util.UUID;

/** Payload of {@code catalog.stock.released.v1}: held stock went back to available (compensation). */
public record StockReleased(UUID orderId, String reason) {
}
