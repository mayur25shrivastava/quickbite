package com.quickbite.common.events;

import java.util.UUID;

/** Payload of {@code payment.payment.failed.v1}: the payment was declined. */
public record PaymentFailed(UUID orderId, String reason) {
}
