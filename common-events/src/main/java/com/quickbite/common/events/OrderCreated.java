package com.quickbite.common.events;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Payload of {@code order.order.created.v1}: a customer placed an order. Prices are the snapshot taken at order time.
 * {@code paymentMethod} is a payment TOKEN (never a card number); null means "use the default".
 * {@code restaurantName} and the item names are included so consumers (read model, notifications) need no extra call.
 */
public record OrderCreated(
        UUID orderId,
        UUID customerId,
        UUID restaurantId,
        String restaurantName,
        List<Item> items,
        BigDecimal totalAmount,
        String currency,
        String deliveryAddress,
        String paymentMethod) {

    public record Item(UUID itemId, String name, int qty, BigDecimal unitPrice) {
    }
}
