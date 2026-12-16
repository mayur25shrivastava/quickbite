package com.quickbite.common.events;

import java.time.Instant;
import java.util.UUID;

/** Payload of {@code order.order.confirmed.v1}: stock reserved and payment completed (produced from Phase 4 on). */
public record OrderConfirmed(UUID orderId, UUID customerId, UUID restaurantId, Instant eta) {
}
