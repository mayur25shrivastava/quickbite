package com.quickbite.orders.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderEventsTest {

    private static Order order() {
        return Order.place(UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(new OrderItem(UUID.randomUUID(), "Pizza", 2, new BigDecimal("249.00"))),
                "INR", "12 Lake Road", Instant.now());
    }

    @Test
    void createdEventCarriesTheOrderSnapshotAndUsesTheOrderIdAsKey() {
        Order order = order();

        EventEnvelope<OrderCreated> event = OrderEvents.created(order, "corr-1");

        assertThat(event.eventType()).isEqualTo(EventTypes.ORDER_CREATED);
        assertThat(event.aggregateId()).isEqualTo(order.getId().toString());
        assertThat(event.producer()).isEqualTo("order-service");
        assertThat(event.correlationId()).isEqualTo("corr-1");
        assertThat(event.payload().orderId()).isEqualTo(order.getId());
        assertThat(event.payload().restaurantName()).isEqualTo("Napoli");
        assertThat(event.payload().totalAmount()).isEqualByComparingTo("498.00");
        assertThat(event.payload().items()).singleElement().satisfies(item -> {
            assertThat(item.name()).isEqualTo("Pizza");
            assertThat(item.qty()).isEqualTo(2);
        });
    }

    @Test
    void cancelledEventCarriesTheReason() {
        Order order = order();
        Instant at = Instant.parse("2026-01-01T10:00:00Z");

        EventEnvelope<OrderCancelled> event = OrderEvents.cancelled(order, "too slow", at, null);

        assertThat(event.eventType()).isEqualTo(EventTypes.ORDER_CANCELLED);
        assertThat(event.aggregateId()).isEqualTo(order.getId().toString());
        assertThat(event.payload().reason()).isEqualTo("too slow");
        assertThat(event.payload().cancelledAt()).isEqualTo(at);
        assertThat(event.correlationId()).isNull();
    }

    @Test
    void everyEventGetsAFreshId() {
        Order order = order();

        assertThat(OrderEvents.created(order, null).eventId()).isNotEqualTo(OrderEvents.created(order, null).eventId());
    }
}
