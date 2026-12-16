package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Payload of {@code delivery.location.updated.v1}: where the courier is while working on an order.
 *
 * @param stage    {@code TO_RESTAURANT} (courier heading to the restaurant) or {@code TO_CUSTOMER} (order picked up)
 * @param progress how far along the current stage the courier is, from 0.0 to 1.0
 */
public record LocationUpdated(
        UUID orderId, UUID courierId, String stage, double lat, double lng, double progress, Instant recordedAt) {
}
