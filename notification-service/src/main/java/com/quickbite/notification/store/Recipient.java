package com.quickbite.notification.store;

import java.math.BigDecimal;
import java.util.UUID;

/** Who an order belongs to, as learned from OrderCreated. */
public record Recipient(UUID orderId, UUID customerId, String restaurantName, BigDecimal totalAmount, String currency) {
}
