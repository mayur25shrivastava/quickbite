package com.quickbite.delivery.tracking;

import com.quickbite.common.web.ApiException;
import com.quickbite.delivery.api.dto.TrackingSnapshot;
import com.quickbite.delivery.config.TrackingProperties;
import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.DeliveryStatus;
import com.quickbite.delivery.store.DeliveryStore;
import com.quickbite.delivery.store.LocationPingStore;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** What the customer sees: the current position of their order, as a one-off answer or as a live stream. */
@Service
public class TrackingService {

    private final DeliveryStore deliveries;
    private final LocationPingStore pings;
    private final TrackingHub hub;
    private final TrackingProperties properties;

    public TrackingService(
            DeliveryStore deliveries, LocationPingStore pings, TrackingHub hub, TrackingProperties properties) {
        this.deliveries = deliveries;
        this.pings = pings;
        this.hub = hub;
        this.properties = properties;
    }

    public TrackingSnapshot snapshot(UUID orderId, UUID customerId) {
        return snapshotOf(ownDelivery(orderId, customerId));
    }

    /**
     * Opens a live stream. The first event is always "snapshot" (the state right now), then "location" and "status"
     * events follow as they happen. The stream is registered BEFORE the snapshot is read, so an update that happens
     * in between is not lost (the client may see it twice, which is harmless: newer position wins).
     */
    public SseEmitter stream(UUID orderId, UUID customerId) {
        Delivery delivery = ownDelivery(orderId, customerId);
        SseEmitter emitter = hub.register(orderId, properties.streamTimeout());
        // Re-read after registering; the delivery may have moved on since the ownership check.
        Delivery current = deliveries.findByOrder(orderId).orElse(delivery);
        hub.sendTo(orderId, emitter, "snapshot", snapshotOf(current));
        if (current.status() == DeliveryStatus.DELIVERED) {
            emitter.complete(); // nothing more will happen
        }
        return emitter;
    }

    /** The order must exist and belong to the caller; anything else is "not found" (do not reveal others' orders). */
    private Delivery ownDelivery(UUID orderId, UUID customerId) {
        return deliveries.findByOrder(orderId)
                .filter(delivery -> customerId.equals(delivery.customerId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No tracking for order " + orderId));
    }

    private TrackingSnapshot snapshotOf(Delivery delivery) {
        return TrackingSnapshot.of(delivery, pings.latest(delivery.orderId()));
    }
}
