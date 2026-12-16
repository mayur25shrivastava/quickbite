package com.quickbite.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventEnvelopeTest {

    @Test
    void ofCreatesEventWithFreshIdVersionAndTimestamp() {
        Instant before = Instant.now();

        EventEnvelope<String> event = EventEnvelope.of(
                "OrderCreated", "order-1", "order-service", "corr-1", null, "payload");

        assertThat(event.eventId()).isNotNull();
        assertThat(event.eventType()).isEqualTo("OrderCreated");
        assertThat(event.version()).isEqualTo(EventEnvelope.CURRENT_VERSION);
        assertThat(event.aggregateId()).isEqualTo("order-1");
        assertThat(event.producer()).isEqualTo("order-service");
        assertThat(event.correlationId()).isEqualTo("corr-1");
        assertThat(event.causationId()).isNull();
        assertThat(event.payload()).isEqualTo("payload");
        assertThat(event.occurredAt()).isBetween(before, Instant.now());
    }

    @Test
    void eachEventGetsAUniqueId() {
        UUID first = EventEnvelope.of("A", "1", "svc", null, null, "x").eventId();
        UUID second = EventEnvelope.of("A", "1", "svc", null, null, "x").eventId();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void requiredFieldsAreEnforced() {
        assertThatThrownBy(() -> EventEnvelope.of(null, "1", "svc", null, null, "x"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> EventEnvelope.of("A", null, "svc", null, null, "x"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> EventEnvelope.of("A", "1", null, null, null, "x"))
                .isInstanceOf(NullPointerException.class);
    }
}
