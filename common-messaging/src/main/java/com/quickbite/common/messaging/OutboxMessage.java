package com.quickbite.common.messaging;

import java.util.UUID;

/** One row of the outbox, ready to be sent to Kafka. {@code traceparent} is the W3C trace context stored with the row (may be null). */
public record OutboxMessage(
        long seq,
        UUID eventId,
        String topic,
        String partitionKey,
        String eventType,
        String correlationId,
        String payload,
        String traceparent) {

    /** A message without trace information (tests, or rows written before tracing existed). */
    public OutboxMessage(
            long seq, UUID eventId, String topic, String partitionKey, String eventType, String correlationId,
            String payload) {
        this(seq, eventId, topic, partitionKey, eventType, correlationId, payload, null);
    }
}
