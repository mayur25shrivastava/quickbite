package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/** Payload of {@code delivery.courier.assigned.v1}: a courier will deliver the order. */
public record CourierAssigned(UUID orderId, UUID courierId, String courierName, Instant eta) {
}
