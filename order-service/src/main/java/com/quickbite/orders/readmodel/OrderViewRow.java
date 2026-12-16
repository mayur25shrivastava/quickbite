package com.quickbite.orders.readmodel;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One row of {@code order_view} as stored (JSON columns still as text). */
public record OrderViewRow(
        UUID orderId,
        UUID customerId,
        UUID restaurantId,
        String restaurantName,
        String status,
        BigDecimal totalAmount,
        String currency,
        String deliveryAddress,
        String itemsJson,
        String timelineJson,
        Instant eta,
        Instant createdAt,
        Instant updatedAt) {
}
