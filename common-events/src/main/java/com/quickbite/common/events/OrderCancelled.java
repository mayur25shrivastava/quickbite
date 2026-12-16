package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/** Payload of {@code order.order.cancelled.v1}: the customer cancelled, or the saga compensated a failure. */
public record OrderCancelled(UUID orderId, UUID customerId, String reason, Instant cancelledAt) {
}
