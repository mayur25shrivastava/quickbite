package com.quickbite.delivery.api.dto;

import com.quickbite.delivery.store.Delivery;
import com.quickbite.delivery.store.LocationPing;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Where an order is right now. The location fields are null until the courier has reported a first position
 * (and while the order has no courier yet).
 */
public record TrackingSnapshot(
        UUID orderId,
        String status,
        UUID courierId,
        String stage,
        Double lat,
        Double lng,
        Double progress,
        Instant updatedAt) {

    public static TrackingSnapshot of(Delivery delivery, Optional<LocationPing> lastPing) {
        return lastPing
                .map(ping -> new TrackingSnapshot(delivery.orderId(), delivery.status().name(), delivery.courierId(),
                        ping.stage(), ping.lat(), ping.lng(), ping.progress(), ping.recordedAt()))
                .orElseGet(() -> new TrackingSnapshot(delivery.orderId(), delivery.status().name(),
                        delivery.courierId(), null, null, null, null, null));
    }
}
