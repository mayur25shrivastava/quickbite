package com.quickbite.orders.readmodel;

import com.quickbite.common.messaging.ProcessedEvents;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.OrderCancelled;
import com.quickbite.common.events.OrderConfirmed;
import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.OrderRejected;
import com.quickbite.orders.api.dto.OrderItemResponse;
import com.quickbite.orders.api.dto.OrderViewResponse.TimelineEntry;
import com.quickbite.orders.domain.OrderStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the read model (CQRS query side) from order events.
 *
 * <p>Each event is applied in one transaction together with its "processed" mark, so applying is atomic and
 * repeatable: a redelivered event is skipped, and an event whose processing failed is retried from scratch.
 * Events of one order arrive in order because they share a Kafka partition key.
 */
@Component
public class OrderProjector {

    static final String CONSUMER = "order-projection";

    private static final Logger log = LoggerFactory.getLogger(OrderProjector.class);
    private static final TypeReference<List<TimelineEntry>> TIMELINE_TYPE = new TypeReference<>() {
    };

    private final OrderViewStore views;
    private final ProcessedEvents processed;
    private final ObjectMapper mapper;

    public OrderProjector(OrderViewStore views, ProcessedEvents processed, ObjectMapper mapper) {
        this.views = views;
        this.processed = processed;
        this.mapper = mapper;
    }

    /**
     * Applies one event given as JSON. Unknown event types are ignored. A malformed event throws
     * IllegalArgumentException (a retry will not fix it; the listener turns that into a poison message for the dead-letter topic).
     */
    @Transactional
    public void project(String json) {
        String type = EventJson.eventTypeOf(json);
        switch (type) {
            case EventTypes.ORDER_CREATED -> applyCreated(EventJson.fromJson(json, OrderCreated.class));
            case EventTypes.ORDER_CONFIRMED -> applyConfirmed(EventJson.fromJson(json, OrderConfirmed.class));
            case EventTypes.ORDER_CANCELLED -> applyCancelled(EventJson.fromJson(json, OrderCancelled.class));
            case EventTypes.ORDER_REJECTED -> applyRejected(EventJson.fromJson(json, OrderRejected.class));
            case EventTypes.COURIER_ASSIGNED -> {
                EventEnvelope<CourierAssigned> e = EventJson.fromJson(json, CourierAssigned.class);
                applyDelivery(e, e.payload().orderId(), OrderStatus.ASSIGNED,
                        "Courier " + e.payload().courierName() + " assigned");
            }
            case EventTypes.ORDER_PICKED_UP -> {
                EventEnvelope<OrderPickedUp> e = EventJson.fromJson(json, OrderPickedUp.class);
                applyDelivery(e, e.payload().orderId(), OrderStatus.PICKED_UP, "Picked up by the courier");
            }
            case EventTypes.ORDER_DELIVERED -> {
                EventEnvelope<OrderDelivered> e = EventJson.fromJson(json, OrderDelivered.class);
                applyDelivery(e, e.payload().orderId(), OrderStatus.DELIVERED, "Delivered");
            }
            default -> log.debug("Projection ignores event type {}", type);
        }
    }

    private void applyCreated(EventEnvelope<OrderCreated> event) {
        if (!processed.markProcessed(CONSUMER, event.eventId())) {
            log.debug("Duplicate event {} skipped", event.eventId());
            return;
        }
        OrderCreated order = event.payload();
        List<OrderItemResponse> items = order.items().stream()
                .map(i -> new OrderItemResponse(i.itemId(), i.name(), i.qty(), i.unitPrice()))
                .toList();
        List<TimelineEntry> timeline = List.of(new TimelineEntry(OrderStatus.PENDING.name(), event.occurredAt(), "Order placed"));
        views.insertIfAbsent(new OrderViewRow(
                order.orderId(), order.customerId(), order.restaurantId(), order.restaurantName(),
                OrderStatus.PENDING.name(), order.totalAmount(), order.currency(), order.deliveryAddress(),
                write(items), write(timeline), null, event.occurredAt(), event.occurredAt()));
    }

    private void applyConfirmed(EventEnvelope<OrderConfirmed> event) {
        // Forward-only: a delivery event of the same order can overtake this one (different topics).
        applyForward(event, event.payload().orderId(), OrderStatus.CONFIRMED, "Order confirmed", event.payload().eta());
    }

    private void applyCancelled(EventEnvelope<OrderCancelled> event) {
        if (!processed.markProcessed(CONSUMER, event.eventId())) {
            return;
        }
        OrderCancelled payload = event.payload();
        moveTo(payload.orderId(), OrderStatus.CANCELLED, payload.reason(), event.occurredAt(), null);
    }

    private void applyRejected(EventEnvelope<OrderRejected> event) {
        if (!processed.markProcessed(CONSUMER, event.eventId())) {
            return;
        }
        OrderRejected payload = event.payload();
        moveTo(payload.orderId(), OrderStatus.REJECTED, payload.reason(), event.occurredAt(), null);
    }

    /**
     * Moves the view to {@code target} only if that is FORWARD. Delivery events come from another topic, so they can arrive out of order or twice. The view only ever moves
     * FORWARD along CONFIRMED, ASSIGNED, PICKED_UP, DELIVERED; an event that would move it sideways or back (or touch a
     * cancelled/rejected order) is recorded as handled and otherwise ignored.
     */
    private void applyDelivery(EventEnvelope<?> event, UUID orderId, OrderStatus target, String reason) {
        applyForward(event, orderId, target, reason, null);
    }

    private void applyForward(
            EventEnvelope<?> event, UUID orderId, OrderStatus target, String reason, Instant eta) {
        if (!processed.markProcessed(CONSUMER, event.eventId())) {
            return;
        }
        String timelineJson = views.lockTimeline(orderId).orElseThrow(
                () -> new IllegalStateException("Read model has no order " + orderId + " yet"));
        List<TimelineEntry> timeline = new ArrayList<>(readTimeline(timelineJson));
        String current = timeline.isEmpty() ? OrderStatus.PENDING.name() : timeline.get(timeline.size() - 1).status();
        if (rank(target.name()) <= rank(current)) {
            log.debug("Delivery event {} ignored, order {} is already {}", target, orderId, current);
            return;
        }
        timeline.add(new TimelineEntry(target.name(), event.occurredAt(), reason));
        views.updateStatus(orderId, target.name(), write(timeline), eta, event.occurredAt());
    }

    /** Position on the delivery path; cancelled and rejected orders rank above everything so nothing moves them. */
    private static int rank(String status) {
        return switch (status) {
            case "PENDING" -> 0;
            case "CONFIRMED" -> 1;
            case "ASSIGNED" -> 2;
            case "PICKED_UP" -> 3;
            case "DELIVERED", "CANCELLED", "REJECTED" -> 99;
            default -> 99;
        };
    }

    private void moveTo(UUID orderId, OrderStatus status, String reason, Instant at, Instant eta) {
        // If the "created" event has not been projected yet this throws, the transaction (including the processed
        // mark) rolls back, and the message is retried: eventual consistency, not data loss.
        String timelineJson = views.lockTimeline(orderId).orElseThrow(
                () -> new IllegalStateException("Read model has no order " + orderId + " yet"));
        List<TimelineEntry> timeline = new ArrayList<>(readTimeline(timelineJson));
        timeline.add(new TimelineEntry(status.name(), at, reason));
        views.updateStatus(orderId, status.name(), write(timeline), eta, at);
    }

    private List<TimelineEntry> readTimeline(String json) {
        try {
            return mapper.readValue(json, TIMELINE_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored timeline is unreadable", e);
        }
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise read model data", e);
        }
    }
}
