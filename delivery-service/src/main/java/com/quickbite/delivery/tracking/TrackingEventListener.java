package com.quickbite.delivery.tracking;

import com.quickbite.common.events.CourierAssigned;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.LocationUpdated;
import com.quickbite.common.events.OrderDelivered;
import com.quickbite.common.events.OrderPickedUp;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.PoisonMessageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Feeds the open streams of THIS instance from Kafka.
 *
 * <p>The consumer group id is random on every start, so every instance gets every event (broadcast), instead of
 * the instances sharing the partitions like a normal consumer group. Offsets are not worth keeping for a live
 * view: a restarted instance starts from the newest event ({@code latest}), and its clients reconnect and receive a
 * fresh snapshot. There are no retry topics either: a lost location update is replaced by the next one.
 */
@Component
public class TrackingEventListener {

    private static final Logger log = LoggerFactory.getLogger(TrackingEventListener.class);

    public static final String LISTENER_ID = "tracking-listener";

    private final TrackingHub hub;

    public TrackingEventListener(TrackingHub hub) {
        this.hub = hub;
    }

    @KafkaListener(
            id = LISTENER_ID,
            groupId = "tracking-#{T(java.util.UUID).randomUUID()}",
            topics = {Topics.LOCATION_UPDATED, Topics.COURIER_ASSIGNED, Topics.ORDER_PICKED_UP, Topics.ORDER_DELIVERED},
            properties = "auto.offset.reset=latest")
    public void onMessage(String json) {
        try {
            handle(json);
        } catch (PoisonMessageException e) {
            log.warn("Ignoring an unreadable tracking event: {}", e.getMessage());
        }
    }

    void handle(String json) {
        String type = EventParsing.eventType(json);
        switch (type) {
            case EventTypes.LOCATION_UPDATED -> {
                LocationUpdated location = EventParsing.parse(json, LocationUpdated.class).payload();
                hub.send(location.orderId(), "location", location);
            }
            case EventTypes.COURIER_ASSIGNED -> {
                var event = EventParsing.parse(json, CourierAssigned.class);
                hub.send(event.payload().orderId(), "status",
                        new StatusMessage(event.payload().orderId(), "ASSIGNED", event.occurredAt()));
            }
            case EventTypes.ORDER_PICKED_UP -> {
                OrderPickedUp pickedUp = EventParsing.parse(json, OrderPickedUp.class).payload();
                hub.send(pickedUp.orderId(), "status",
                        new StatusMessage(pickedUp.orderId(), "PICKED_UP", pickedUp.pickedUpAt()));
            }
            case EventTypes.ORDER_DELIVERED -> {
                OrderDelivered delivered = EventParsing.parse(json, OrderDelivered.class).payload();
                hub.send(delivered.orderId(), "status",
                        new StatusMessage(delivered.orderId(), "DELIVERED", delivered.deliveredAt()));
                hub.complete(delivered.orderId());
            }
            default -> log.debug("Ignoring event of type {}", type);
        }
    }
}
