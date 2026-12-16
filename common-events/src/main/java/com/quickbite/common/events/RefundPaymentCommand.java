package com.quickbite.common.events;

import java.util.UUID;

/**
 * Compensation command on {@code order.saga.command.v1}: pay a completed charge back. Safe to send more than once and
 * safe when nothing was charged. The payment service ALWAYS answers with {@code PaymentRefunded}; when nothing had been
 * charged that event has {@code paymentId == null} and amount 0.
 */
public record RefundPaymentCommand(UUID orderId, String reason) {
}
