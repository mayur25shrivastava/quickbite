package com.quickbite.orders.saga.orchestration;

/**
 * Where the orchestrated saga of one order is. Happy path: STOCK_PENDING, PAYMENT_PENDING, COMPLETED.
 * Compensation runs backwards (refund first, then release the stock): REFUND_PENDING, RELEASE_PENDING, CANCELLED.
 */
public enum SagaState {
    /** ReserveStock sent, waiting for StockReserved / StockRejected. */
    STOCK_PENDING,
    /** ChargePayment sent, waiting for PaymentCompleted / PaymentFailed. */
    PAYMENT_PENDING,
    /** Compensation: RefundPayment sent, waiting for PaymentRefunded. */
    REFUND_PENDING,
    /** Compensation: ReleaseStock sent, waiting for StockReleased. */
    RELEASE_PENDING,

    /** Paid; the order is CONFIRMED. Finished. */
    COMPLETED,
    /** Stock was not available; the order is REJECTED. Finished. */
    REJECTED,
    /** Compensation finished; the order is CANCELLED. Finished. */
    CANCELLED,
    /** A compensation step never answered after all attempts: needs a human. Finished (for the machine). */
    STUCK;

    public boolean isFinished() {
        return this == COMPLETED || this == REJECTED || this == CANCELLED || this == STUCK;
    }
}
