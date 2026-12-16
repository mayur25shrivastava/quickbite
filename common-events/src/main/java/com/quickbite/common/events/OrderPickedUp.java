package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/** Payload of {@code delivery.order.pickedup.v1}: the courier collected the order at the restaurant. */
public record OrderPickedUp(UUID orderId, UUID courierId, Instant pickedUpAt) {
}
