package com.quickbite.orders.application;

import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.OrderRejected;
import com.quickbite.orders.domain.Order;
import java.time.Instant;
import java.util.List;

/** Builds the events the order-service publishes. The aggregate id (= Kafka key) is always the order id. */
public final class OrderEvents {

    public static final String PRODUCER = "order-service";

    private OrderEvents() {
    }

    /** Call inside a transaction (reads the lazy item list). */
    public static EventEnvelope<OrderCreated> created(Order order, String correlationId) {
        return created(order, null, correlationId);
    }

    /** {@code paymentMethod} is a payment token chosen by the customer (null = payment-service default). */
    public static EventEnvelope<OrderCreated> created(Order order, String paymentMethod, String correlationId) {
        List<OrderCreated.Item> items = order.getItems().stream()
                .map(i -> new OrderCreated.Item(i.getItemId(), i.getName(), i.getQty(), i.getUnitPrice()))
                .toList();
        OrderCreated payload = new OrderCreated(
                order.getId(), order.getCustomerId(), order.getRestaurantId(), order.getRestaurantName(),
                items, order.getTotalAmount(), order.getCurrency(), order.getDeliveryAddress(), paymentMethod);
        return EventEnvelope.of(
                EventTypes.ORDER_CREATED, order.getId().toString(), PRODUCER, correlationId, null, payload);
    }

    public static EventEnvelope<OrderCancelled> cancelled(
            Order order, String reason, Instant cancelledAt, String correlationId) {
        OrderCancelled payload = new OrderCancelled(order.getId(), order.getCustomerId(), reason, cancelledAt);
        return EventEnvelope.of(
                EventTypes.ORDER_CANCELLED, order.getId().toString(), PRODUCER, correlationId, null, payload);
    }

    public static EventEnvelope<OrderConfirmed> confirmed(Order order, Instant eta, String correlationId) {
        OrderConfirmed payload = new OrderConfirmed(order.getId(), order.getCustomerId(), order.getRestaurantId(), eta);
        return EventEnvelope.of(
                EventTypes.ORDER_CONFIRMED, order.getId().toString(), PRODUCER, correlationId, null, payload);
    }

    public static EventEnvelope<OrderRejected> rejected(Order order, String reason, String correlationId) {
        OrderRejected payload = new OrderRejected(order.getId(), order.getCustomerId(), reason);
        return EventEnvelope.of(
                EventTypes.ORDER_REJECTED, order.getId().toString(), PRODUCER, correlationId, null, payload);
    }
}
