package com.quickbite.common.events;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Standard wrapper for every event published to Kafka.
 *
 * <p>The envelope carries the metadata every consumer needs (identity for de-duplication,
 * correlation for tracing, a schema version for evolution); the business data is in {@code payload}.
 *
 * @param eventId       unique id of this event; consumers use it for de-duplication
 * @param eventType     logical type, e.g. "OrderCreated"
 * @param version       schema version of the payload
 * @param occurredAt    when the event happened (producer clock)
 * @param correlationId id that ties together everything triggered by one user request
 * @param causationId   id of the event or command that directly caused this one (may be null)
 * @param aggregateId   id of the aggregate this event is about; also used as the Kafka partition key
 * @param producer      name of the service that produced the event
 * @param payload       the event data
 */
public record EventEnvelope<T>(
        UUID eventId,
        String eventType,
        int version,
        Instant occurredAt,
        String correlationId,
        String causationId,
        String aggregateId,
        String producer,
        T payload) {

    public static final int CURRENT_VERSION = 1;

    public EventEnvelope {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(producer, "producer");
    }

    /** Creates a new event with a fresh id and the current time. */
    public static <T> EventEnvelope<T> of(
            String eventType,
            String aggregateId,
            String producer,
            String correlationId,
            String causationId,
            T payload) {
        return new EventEnvelope<>(
                UUID.randomUUID(),
                eventType,
                CURRENT_VERSION,
                Instant.now(),
                correlationId,
                causationId,
                aggregateId,
                producer,
                payload);
    }
}
