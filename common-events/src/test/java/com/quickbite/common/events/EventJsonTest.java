package com.quickbite.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventJsonTest {

    private static OrderCreated sample() {
        return new OrderCreated(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "Napoli Corner",
                List.of(new OrderCreated.Item(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                new BigDecimal("498.00"), "INR", "12 Lake Road", "tok_success");
    }

    @Test
    void envelopeSurvivesARoundTrip() {
        OrderCreated payload = sample();
        EventEnvelope<OrderCreated> original = EventEnvelope.of(
                EventTypes.ORDER_CREATED, payload.orderId().toString(), "order-service", "corr-1", null, payload);

        EventEnvelope<OrderCreated> parsed = EventJson.fromJson(EventJson.toJson(original), OrderCreated.class);

        assertThat(parsed).isEqualTo(original);
        assertThat(parsed.payload().items()).hasSize(1);
        assertThat(parsed.payload().totalAmount()).isEqualByComparingTo("498.00");
    }

    @Test
    void timestampsAreWrittenAsIsoStrings() {
        EventEnvelope<OrderCancelled> event = new EventEnvelope<>(
                UUID.randomUUID(), EventTypes.ORDER_CANCELLED, 1, Instant.parse("2026-01-01T10:00:00Z"),
                null, null, "agg", "order-service",
                new OrderCancelled(UUID.randomUUID(), UUID.randomUUID(), "changed my mind", Instant.parse("2026-01-01T10:00:00Z")));

        String json = EventJson.toJson(event);

        assertThat(json).contains("\"occurredAt\":\"2026-01-01T10:00:00Z\"");
        assertThat(json).contains("\"cancelledAt\":\"2026-01-01T10:00:00Z\"");
    }

    @Test
    void unknownFieldsAreIgnoredSoProducersCanAddFields() {
        OrderCreated payload = sample();
        EventEnvelope<OrderCreated> original = EventEnvelope.of(
                EventTypes.ORDER_CREATED, payload.orderId().toString(), "order-service", null, null, payload);
        String json = EventJson.toJson(original).replace("\"producer\"", "\"someNewField\":42,\"producer\"");

        EventEnvelope<OrderCreated> parsed = EventJson.fromJson(json, OrderCreated.class);

        assertThat(parsed.eventId()).isEqualTo(original.eventId());
    }

    @Test
    void eventTypeCanBeReadWithoutKnowingThePayload() {
        OrderCreated payload = sample();
        String json = EventJson.toJson(EventEnvelope.of(
                EventTypes.ORDER_CREATED, payload.orderId().toString(), "order-service", null, null, payload));

        assertThat(EventJson.eventTypeOf(json)).isEqualTo("OrderCreated");
    }

    @Test
    void garbageIsRejectedWithAnIllegalArgumentException() {
        assertThatThrownBy(() -> EventJson.fromJson("{not json", OrderCreated.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventJson.eventTypeOf("{\"a\":1}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventJson.eventTypeOf("nope"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void envelopeWithoutMandatoryFieldsIsRejected() {
        String json = "{\"eventType\":\"OrderCreated\",\"payload\":{}}";

        assertThatThrownBy(() -> EventJson.fromJson(json, OrderCreated.class))
                .isInstanceOf(RuntimeException.class);
    }
}
