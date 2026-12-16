package com.quickbite.payment.saga;

import java.util.UUID;

/**
 * StockReserved arrived before the OrderCreated event of the same order was processed (two different topics, so no
 * ordering between them). Temporary: the retry topic delivers it again a few seconds later.
 */
public class PaymentRequestNotFoundException extends RuntimeException {

    public PaymentRequestNotFoundException(UUID orderId) {
        super("No payment request known yet for order " + orderId);
    }
}
