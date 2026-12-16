package com.quickbite.common.events;

import java.util.UUID;

/** Payload of {@code order.order.rejected.v1}: the order could not be fulfilled (for example, no stock). */
public record OrderRejected(UUID orderId, UUID customerId, String reason) {
}
