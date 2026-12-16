package com.quickbite.common.events;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Command on {@code order.saga.command.v1}, sent by the order orchestrator to the payment service: charge the customer.
 * {@code method} is a payment TOKEN (never a card number); null means "use the default". The payment service answers
 * with {@code PaymentCompleted} or {@code PaymentFailed}.
 */
public record ChargePaymentCommand(UUID orderId, UUID customerId, BigDecimal amount, String currency, String method) {
}
