package com.quickbite.common.events;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Payload of {@code payment.payment.refunded.v1}: a completed payment was paid back (compensation).
 * With orchestration it is also the answer to every RefundPayment command: {@code paymentId == null} and amount 0
 * mean "nothing had been charged, nothing to refund".
 */
public record PaymentRefunded(UUID orderId, UUID paymentId, BigDecimal amount) {
}
