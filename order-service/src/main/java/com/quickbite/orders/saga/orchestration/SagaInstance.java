package com.quickbite.orders.saga.orchestration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** The orchestrator's record of one order's saga. Immutable: the {@code with...} methods return a changed copy. */
public record SagaInstance(
        UUID orderId,
        SagaState state,
        UUID customerId,
        BigDecimal totalAmount,
        String currency,
        String paymentMethod,
        String correlationId,
        int attempts,
        Instant deadline,
        Instant createdAt,
        Instant updatedAt) {

    /** Moves to another state: attempts restart at 0; a finished state has no deadline. */
    public SagaInstance moveTo(SagaState next, Instant newDeadline, Instant now) {
        return new SagaInstance(orderId, next, customerId, totalAmount, currency, paymentMethod, correlationId,
                0, next.isFinished() ? null : newDeadline, createdAt, now);
    }

    /** Same state, one more timeout used, new deadline. */
    public SagaInstance retry(Instant newDeadline, Instant now) {
        return new SagaInstance(orderId, state, customerId, totalAmount, currency, paymentMethod, correlationId,
                attempts + 1, newDeadline, createdAt, now);
    }
}
