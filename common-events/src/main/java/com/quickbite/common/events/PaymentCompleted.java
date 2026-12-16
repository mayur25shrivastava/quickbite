package com.quickbite.common.events;

import java.math.BigDecimal;
import java.util.UUID;

/** Payload of {@code payment.payment.completed.v1}. */
public record PaymentCompleted(UUID orderId, UUID paymentId, BigDecimal amount, String method) {
}
