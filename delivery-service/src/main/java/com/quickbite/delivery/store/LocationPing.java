package com.quickbite.delivery.store;

import java.time.Instant;
import java.util.UUID;

/** One stored position of a courier. {@code stage} is a {@code TrackingStage} name. */
public record LocationPing(
        UUID orderId, UUID courierId, String stage, double lat, double lng, double progress, Instant recordedAt) {
}
