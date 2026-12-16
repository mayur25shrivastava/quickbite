package com.quickbite.common.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The orchestrator's commands must survive the JSON round trip (they are written to the outbox as JSON). */
class CommandEventsTest {

    private static <T> EventEnvelope<T> envelope(String type, UUID orderId, T payload) {
        return EventEnvelope.of(type, orderId.toString(), "order-service", "corr-1", null, payload);
    }

    @Test
    void reserveStockRoundTrips() {
        UUID orderId = UUID.randomUUID();
        var original = envelope(EventTypes.RESERVE_STOCK, orderId,
                new ReserveStockCommand(orderId, List.of(new ReserveStockCommand.Line(UUID.randomUUID(), 2))));

        assertThat(EventJson.fromJson(EventJson.toJson(original), ReserveStockCommand.class)).isEqualTo(original);
    }

    @Test
    void chargePaymentRoundTripsAndKeepsAMissingMethodNull() {
        UUID orderId = UUID.randomUUID();
        var original = envelope(EventTypes.CHARGE_PAYMENT, orderId,
                new ChargePaymentCommand(orderId, UUID.randomUUID(), new BigDecimal("249.00"), "INR", null));

        var parsed = EventJson.fromJson(EventJson.toJson(original), ChargePaymentCommand.class);

        assertThat(parsed.payload().method()).isNull();
        assertThat(parsed.payload().amount()).isEqualByComparingTo("249.00");
    }

    @Test
    void compensationCommandsRoundTrip() {
        UUID orderId = UUID.randomUUID();
        var release = envelope(EventTypes.RELEASE_STOCK, orderId, new ReleaseStockCommand(orderId, "payment failed"));
        var refund = envelope(EventTypes.REFUND_PAYMENT, orderId, new RefundPaymentCommand(orderId, "timed out"));

        assertThat(EventJson.fromJson(EventJson.toJson(release), ReleaseStockCommand.class)).isEqualTo(release);
        assertThat(EventJson.fromJson(EventJson.toJson(refund), RefundPaymentCommand.class)).isEqualTo(refund);
    }

    @Test
    void eventTypeCanBeReadWithoutKnowingThePayloadClass() {
        UUID orderId = UUID.randomUUID();
        String json = EventJson.toJson(envelope(EventTypes.RELEASE_STOCK, orderId,
                new ReleaseStockCommand(orderId, "x")));

        assertThat(EventJson.eventTypeOf(json)).isEqualTo("ReleaseStock");
    }

    @Test
    void refundedEventCanMeanNothingWasCharged() {
        UUID orderId = UUID.randomUUID();
        var original = envelope(EventTypes.PAYMENT_REFUNDED, orderId,
                new PaymentRefunded(orderId, null, BigDecimal.ZERO));

        var parsed = EventJson.fromJson(EventJson.toJson(original), PaymentRefunded.class);

        assertThat(parsed.payload().paymentId()).isNull();
    }
}
