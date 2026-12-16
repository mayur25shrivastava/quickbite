package com.quickbite.orders.api.dto;

import com.quickbite.orders.domain.Order;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * An order as the command side knows it (the strongly consistent write model). It is what POST returns and what is
 * stored to replay an idempotent request.
 */
public record OrderResponse(
        UUID id,
        String status,
        UUID restaurantId,
        String restaurantName,
        List<OrderItemResponse> items,
        BigDecimal totalAmount,
        String currency,
        String deliveryAddress,
        Instant createdAt) {

    /** Call inside a transaction (the items are loaded lazily). */
    public static OrderResponse from(Order order) {
        List<OrderItemResponse> items = order.getItems().stream()
                .map(OrderItemResponse::from)
                .sorted(Comparator.comparing(OrderItemResponse::name).thenComparing(OrderItemResponse::itemId))
                .toList();
        return new OrderResponse(
                order.getId(), order.getStatus().name(), order.getRestaurantId(), order.getRestaurantName(),
                items, order.getTotalAmount(), order.getCurrency(), order.getDeliveryAddress(), order.getCreatedAt());
    }
}
