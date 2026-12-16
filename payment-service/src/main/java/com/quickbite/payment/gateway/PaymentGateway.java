package com.quickbite.payment.gateway;

import java.math.BigDecimal;

/**
 * The outside payment provider. Only a mock exists; a real provider (Stripe, Razorpay) would implement the same two
 * methods. The idempotency key is the order id: asking twice for the same key must not charge twice.
 */
public interface PaymentGateway {

    /**
     * @return the provider's decision (approved or declined). A decline is a normal business answer, not an exception.
     * @throws GatewayException when the provider could not be reached or timed out (temporary: the caller retries)
     */
    ChargeResult charge(String idempotencyKey, BigDecimal amount, String currency, String method);

    /** Pays a completed charge back. Idempotent per key. */
    void refund(String idempotencyKey, BigDecimal amount, String currency);
}
