package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/** Payload of {@code delivery.order.delivered.v1}: the order reached the customer. */
public record OrderDelivered(UUID orderId, UUID courierId, Instant deliveredAt) {
}
