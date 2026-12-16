package com.quickbite.payment.store;

import java.math.BigDecimal;
import java.util.UUID;

/** The outcome of charging one order. */
public record Payment(
        UUID id,
        UUID orderId,
        BigDecimal amount,
        String currency,
        String method,
        PaymentStatus status,
        String failureReason) {
}
