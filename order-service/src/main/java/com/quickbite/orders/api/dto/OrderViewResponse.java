package com.quickbite.orders.api.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An order as the read model knows it: built from events, so it can lag the write side by a moment
 * (eventual consistency). Includes the status timeline.
 */
public record OrderViewResponse(
        UUID orderId,
        String status,
        UUID restaurantId,
        String restaurantName,
        List<OrderItemResponse> items,
        BigDecimal totalAmount,
        String currency,
        String deliveryAddress,
        List<TimelineEntry> timeline,
        Instant eta,
        Instant createdAt,
        Instant updatedAt) {

    public record TimelineEntry(String status, Instant at, String reason) {
    }
}
