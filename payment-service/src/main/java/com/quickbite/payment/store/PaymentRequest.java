package com.quickbite.payment.store;

import java.math.BigDecimal;
import java.util.UUID;

/** What must be paid for an order, remembered from the OrderCreated event. */
public record PaymentRequest(UUID orderId, UUID customerId, BigDecimal amount, String currency, String method) {
}
